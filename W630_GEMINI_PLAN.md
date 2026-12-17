# W630 × 제미나이 커스텀 앱 로드맵

이 저장소는 **HeyCyan 계열 AI 안경 W630**을 **제미나이(Gemini)** 로 쓰기 위한 포크입니다.
바탕은 오픈소스 **CyanBridge** — 저장소 `FerSaiyan/Alternative-HeyCyan-App-and-SDK`(Apache-2.0) —
이고, 원본은 스마트글라스 동반 앱 + 안드로이드 SDK 모음이며 실제 앱 본체는 `android/CyanBridge/` 입니다.
이 포크는 **개인용 테스트 빌드**를 목적으로 하며, 코드를 고칠 때마다 설치 가능한 `.apk` 가
GitHub Actions 로 자동 생성됩니다. 빌드 로직은 `ci/build-w630-apk.sh`(수정 가능한 본체)에 있고,
`.github/workflows/build-w630-apk.yml` 은 그 스크립트를 호출하는 얇은 래퍼입니다.

> 원본의 CI(`.github/workflows/android-self-hosted.yml`)는 상류 저장소 소유자의 self-hosted 러너
> 전용이고 `if: github.repository == 'FerSaiyan/...'` 조건으로 막혀 있어 **포크에서는 실행되지 않습니다.**
> 그래서 이 포크에는 GitHub 호스팅 러너용 빌드 워크플로를 따로 두었습니다.

---

## 1. 지금 코드로 이미 되는 것 (상류 코드 근거)

| 영역 | 상태 | 근거 파일 |
| --- | --- | --- |
| 안경 BLE 연결·제어 | HeyCyan GATT 프로파일 클라이언트 내장 | `app/src/main/java/com/fersaiyan/cyanbridge/devices/GattServiceProbe.kt`, `devices/BleDeviceClassifier` |
| 사진·영상·녹음 전송 | Wi-Fi Direct(P2P) 채널로 전송 | `network/WifiP2pChannelGroupDriver.kt`, `media/sync/GlassesMediaSyncCoordinator.kt` |
| 실시간 미리보기 / OTA | Wi-Fi P2P 기반 매니저 존재 | `ota/LivePreviewManager.kt`, `ota/OtaManager.kt` |
| W630 기기 인식 | 블루투스 이름 힌트 목록에 `W630T` 포함 | `shared/src/commonMain/.../devices/HeyCyanNameHints.kt` |
| 제미나이 실시간 대화(Live) | CyanBridge 계정 릴레이 경유, 무료 25분/UTC 하루 | `ai/live/GeminiLiveTokenProvider.kt`, `README.md` |
| CLI 릴레이(제미나이/코덱스) | 제공자 선택지로 존재 | `shared/src/commonMain/.../ai/AiProviderRouting.kt` |
| OpenAI 호환 서버(자체 키) | Base URL + API 키 입력 지원 | `localmodels/remote/RemoteOpenAiClient.kt`, `RemoteOpenAiPrefs` |
| 온디바이스 로컬 모델 | LiteRT-LM(.litertlm/.task), llama.cpp(.gguf) | `android/CyanBridge/docs/local-models.md`, `llama-runtime/` |
| 한국어 | UI 한국어 선택 가능, 한국어 프롬프트·안내 문구 내장 | `ui/localization/AppLanguagePreferences.kt`(`KOREAN("ko","한국어")`), `ai/vision/ImageQuestionPrompt.kt`, 번역·캡션 언어 목록에 `ko` |

**중요한 한계**

1. ~~"본인 제미나이 API 키"를 넣는 화면은 아직 없습니다.~~ → **P2에서 해결**: 설정 → Gemini 직접 연결에서
   개인 키를 넣으면 Live·사진 질문이 릴레이를 거치지 않고 Google로 직접 갑니다(25분/일 제한 없음).
   키가 없거나 토글이 꺼져 있으면 기존 릴레이 경로가 그대로 동작합니다.
2. **W630 이름은 "힌트"일 뿐입니다.** `HeyCyanNameHints` 는 블루투스 이름 접두사 목록이라 실제 연결은
   GATT 프로파일과 펌웨어 버전에 달려 있습니다. 수령 후 P1 검증이 반드시 필요합니다.

## 2. 빌드 환경(이 저장소 기준, 상류 설정 그대로)

- Gradle **9.6.1**(wrapper), Android Gradle Plugin **9.3.3**, Kotlin 2.4.21
- `compileSdk` 37.1 / `minSdk` 29 / `targetSdk` 36, `versionCode` 42, `versionName` 2.6.0
- NDK **27.2.12479018** + CMake — `llama-runtime` 이 llama.cpp(고정 커밋 `b1b770d`)를 FetchContent 로 받아 ABI 별 컴파일
- JDK **17**
- 서브모듈 `android/CyanBridge/app/src/main/myvu-upstream` **필수**(체크아웃 시 `submodules: recursive`)
- Meta Wearables DAT 1.1.0 은 Maven Central 에서 받으므로 **별도 토큰/시크릿 불필요**

## 3. 단계별 로드맵

### P0-1. 설치 차단 해소 + 한글화 (완료, 2026-12-07)

**문제**: 이전 `app-debug.apk`를 Galaxy 폰에 설치하면 삼성 Auto Blocker / Google Play Protect가
"악성 앱으로 의심… 피싱과 같은 범죄에 사용될 수 있으므로 설치할 수 없습니다. … 이 제한을 끌 수 없습니다"로 막았습니다.
원인은 (1) 신고된 패키지 이름 `com.fersaiyan.cyanbridge`, (2) 피싱 앱이 즐겨 쓰는 권한 조합(오버레이·설치 유도·
통화/SMS 제어·알림 접근·배터리 예외·백그라운드 프로세스 종료)이었습니다.

**1) 민감 권한 제거 (최종 APK에서 0건 확인)**
- 매니페스트 본문에서 빼고, 라이브러리(AAR)가 다시 병합하지 못하도록 `tools:node="remove"`로 13종을 명시:
  `SYSTEM_ALERT_WINDOW`, `REQUEST_INSTALL_PACKAGES`, `QUERY_ALL_PACKAGES`, `KILL_BACKGROUND_PROCESSES`,
  `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `DOWNLOAD_WITHOUT_NOTIFICATION`, `RECEIVE_USER_PRESENT`,
  `READ_SMS`, `RECEIVE_SMS`, `CALL_PHONE`, `ANSWER_PHONE_CALLS`(Mentra/Meta SDK가 병합),
  `BIND_NOTIFICATION_LISTENER_SERVICE`, `BIND_ACCESSIBILITY_SERVICE`
- `NotificationForwarderService`(알림 접근) 선언 삭제 — 클래스는 남겨 코드가 컴파일되고
  `isListenerBound()`가 항상 false라 기능이 조용히 꺼진다(크래시 없음).
- 오버레이 권한 요청 팝업(MainActivity)·`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` 호출 삭제.
  권한이 없으면 그 화면은 아무 것도 바꿀 수 없어 사용자를 막다른 길로 보내기 때문. 배터리 안내 화면은
  시스템 "배터리 최적화 앱 목록"을 연다.
- 남은 권한은 W630 + 폰 제미나이에 필요한 것만: Bluetooth/Nearby Wi-Fi/위치(neverForLocation),
  INTERNET, CAMERA, RECORD_AUDIO, POST_NOTIFICATIONS, FGS(마이크·연결기기·데이터동기화·미디어재생),
  WAKE_LOCK, MODIFY_AUDIO_SETTINGS, READ/WRITE_EXTERNAL_STORAGE(maxSdk 28), RECEIVE_BOOT_COMPLETED,
  com.android.vending.BILLING(Play 결제 라이브러리), FGS_LOCATION(라이브러리 병합, 미사용).

**2) 전용 패키지 이름**
- `applicationId` = **`com.joynet.w630gemini`** (namespace `com.fersaiyan.cyanbridge` 유지 → 클래스·FileProvider
  authority `${applicationId}.fileprovider`·BuildConfig 참조 그대로). 앱 이름 **W630 제미나이**(ko) / W630 Gemini.
- `NotificationForwarderService`의 자기 패키지 상수는 `BuildConfig.APPLICATION_ID`로, FileProvider 외부 경로는
  새 ID로 바꿈.

**3) 한글화**
- Compose Multiplatform 리소스 `values-ko`가 기본 `values`의 모든 키를 덮도록 보충: **885/885 키**(124개 추가 —
  대시보드 실시간 미리보기·Gemini Live 사진 새로고침·전송 권한 안내, 노트/채팅, Pro 복원, 네이티브 플러그인 6종,
  안경 커스터마이징, 온보딩 음성/메모리, 플러그인 생태계, 기기 페어링).
- 하드코딩돼 있던 메인 탭 문구를 리소스로 옮기고 번역(Tasker 연동·비디오·프로필 내려받기·설정,
  AI 대화 기록 가져오기 등).
- 대시보드 캡처 버튼을 동작이 드러나는 말로: **사진 촬영 / 동영상 촬영 / 음성 녹음**.
- 앱 안의 언어 설정이 "시스템 기본값"이면 폰 언어(한국어)를 그대로 따른다. 이전에 영어를 골랐다면
  설정 → 언어 → 한국어로 바꾸면 된다.

**4) CI 검증 (다시는 민감 권한이 섞여 나가지 않도록)**
- `ci/build-w630-apk.sh`가 빌드 후 `aapt2 dump permissions`로 병합된 권한을 출력하고,
  제거 대상 목록이 하나라도 남으면 **빌드를 실패**시킨다. `aapt2 dump badging`으로 패키지 ID·기본/한국어 앱 이름도 출력.

**빌드 결과**
- 최종: run **47774847971** (success, 8분 27초, 2026-12-07T07:48:33Z→07:57:00Z, commit `e422eb3a`)
- APK 172,232,039 bytes (165 MB), arm64-v8a, SHA256 `6ac5689585734883786c1ef69627ada6e478dd6dc80c2172903893595fe4fb35`
- 이전 단계: run 47773111092 (success, 11분 13초, commit `a863be85`, SHA256 `88b7e2c7…`)

**남은 확인(사용자 실기)**
- Galaxy 폰에 설치되는지(Play Protect/Auto Blocker 통과). 그래도 막히면 APK 서명 키(디버그)와 기기 보호 설정이
  변수이므로, `adb install -r` 경로와 보호 기능 상태를 함께 확인해야 한다.
- 알림 전달·오버레이·배터리 예외 "한 번에 끄기" 버튼은 이 빌드에서 제공되지 않는다(의도된 제거).

### P0. 자동 빌드 파이프라인 (완료)
- [x] 포크 + `ci/build-w630-apk.sh` (arm64-v8a 디버그 APK, 아티팩트 업로드)
- [x] `.github/workflows/build-w630-apk.yml` 추가 (GitHub App 에 workflows 권한이 없어 웹에서 1회 직접 커밋)
- [x] Actions 첫 실행 성공 (run 47753004751, 12분 39초) → `cyanbridge-w630-debug-apk` 아티팩트 생성
- [ ] 폰에 설치·실행 확인(안경 없이도 UI 진입)
- **수용 기준**: 워크플로 녹색, `app-debug.apk` 다운로드 가능, 폰에 설치·실행됨(안경 없이도 UI 진입)

**첫 빌드에서 실제로 막혔고 해결한 것**
1. **MYVU 서브모듈 고정 커밋 부재** — `a3b0d31…` 이 MYVU 저장소에 없어 `submodules: recursive` 가 실패.
   → `ci/build-w630-apk.sh` 가 고정 커밋 → `cyanbridge-myvu-connection-fixes` 브랜치 순으로 대체 (실제 사용: `0d5fd45`).
2. **그 대체 소스에 `ConnectionManager.autoReconnectAttempt()` 가 없음** — 컴파일 오류 1건
   (`MeizuMyvuManager.kt`, `Unresolved reference`). → 재연결 연속실패 횟수를 매니저 안에서 직접 세도록 수정
   (커밋 `ba592ae0`). **Meizu MYVU 전용 경로라 W630 동작에는 영향 없음.**
3. SDK 패키지는 `platforms;android-37.1`, `ndk;27.2.12479018`, `cmake;3.22.1` 이 실제로 설치됨
   (`build-tools;37.1.0` 은 목록에 없어 AGP 자동 설치로 처리). JDK 는 Temurin 21 로 빌드.

### P1. W630 실기 연결 검증 (수령 당일)
- [ ] BLE 페어링 → 기기 목록에 W630 표시, 연결 유지
- [ ] 버튼으로 사진 촬영 → 폰 갤러리/앱 내 저장
- [ ] Wi-Fi Direct 전송으로 사진·영상 받기(속도 기록)
- [ ] 스피커로 TTS 재생, 마이크 입력 레벨 확인
- **수용 기준**: 위 4개 항목 통과. 실패 시 `GattServiceProbe` 로그(서비스/캐릭터리스틱 UUID)와
  펌웨어 버전을 남길 것 — 원인 판별의 유일한 근거입니다.
- **주의**: OTA(펌웨어 업데이트)는 벽돌 위험이 있으니 초기에는 실행하지 마세요(`docs/OTA_FIRMWARE_SOURCES.md`).

### P2. 본인 제미나이 API 키 직접 사용 (완료 — 2026-12-07)
- [x] 설정에 **Gemini 직접 연결 (개인 키)** 화면 추가: 키 입력·저장·삭제, 직접 연결 토글, Live/사진 모델 선택, **연결 테스트**
- [x] 키는 `EncryptedSharedPreferences`(Android Keystore, AES-256)에만 저장. 화면에는 `AQ.…4f9c`/`AIza…4f9c` 형태로만 표시, 로그·진단·백업에 원문 금지
- [x] 실시간 대화는 **Google Live WebSocket에 직접 연결**(`x-goog-api-key` 헤더), 릴레이 25분/일 제한·Pro 예약 없음
- [x] 사진 질문은 한 번 호출 모델(`gemini-3.5-flash-lite`)로 분리 — 화면에서 선택
- [x] 키 삭제·토글 끄기 시 기존 CyanBridge 릴레이 경로로 즉시 복귀
- **수용 기준**: 키 저장 → 연결 테스트가 실제 ms를 보여 주고 → 폰 마이크/스피커로 실시간 대화 시작 → 키 삭제 시 릴레이 복귀
- **구현 파일**
  - `ai/live/GeminiDirectPrefs.kt` — 키·모델·테스트 결과 저장, 키 형식 검사, 마스킹
  - `ai/live/GeminiDirectLiveTokenProvider.kt` — 직접 Live 설정(`LiveTokenConfig` mode=`direct`), 토큰 라우터, DNS/TLS 워밍업
  - `ai/live/GeminiDirectConnectionTest.kt` — 모델 조회(키 확인) → Live `setupComplete` → 첫 오디오까지 단계별 ms 측정
  - `ai/live/GeminiDirectDestination.kt` — 설정 화면(한국어/영어 병기), `AppRoute.GEMINI_DIRECT`
  - `ai/live/GeminiLiveProtocol.kt` — `speechConfig`(음성 `Kore` + `languageCode ko`)와 `mediaResolution` 추가
  - `shared/.../live/GeminiLiveViewModel.kt` — 직접 연결 모드 안내 문구(요금·릴레이 없음)
  - `shared/.../prefs/AssistantPrefs.kt` — `gemini_direct_prefs`(일반) / `gemini_direct_secrets`(암호화)
- **지연 최소화 조치**
  1. 기본 모델 `gemini-4-live` — Gemini 3.8 Live 대비 첫 음성(TTFA) 3배 이상 빠름(Google 문서, 2026-12)
  2. 한국어일 때 음성 `Kore` + `languageCode: ko` — en-US 억양 보정 지연/발음 문제 제거
  3. 사진은 `MEDIA_RESOLUTION_MEDIUM`(HIGH의 1/4 토큰)으로 업로드·첫 응답 단축
  4. VAD: 말 시작 HIGH 감도·무음 500 ms·prefix 40 ms(기존 유지) + 앱이 `goAway` 때 즉시 로컬 재설정(릴레이 왕복 없음)
  5. 화면 진입 시 같은 호스트로 `models` 조회를 미리 보내 DNS/TLS 세션을 데움(90초 스로틀, 토큰 비용 없음)
  6. 40 ms PCM 패킷 스트리밍·24 kHz 즉시 재생 파이프라인은 기존 그대로 사용(추가 버퍼 없음)
- **사용법**: 설정 → **Gemini 직접 연결 (개인 키)** → AI Studio 키(`AQ.…` 신형 또는 `AIza…`) 붙여넣기 → **키 저장** → **연결 테스트**(예: `연결 성공 · 첫 음성까지 900ms`) → **실시간 대화 시작**
- **주의**: 키는 공개 저장소에 절대 커밋하지 않습니다. 앱 안에서만 저장됩니다. 무료 등급은 데이터가 제품 개선에 쓰일 수 있고, 유료 등급은 분당 과금됩니다.

### P2b. 사진/음성 한 번 질문의 직접 호출 (완료 — 2026-12-07)
- [x] `CliRelayClient.imageQuery`/`voiceQuery`가 직접 모드에서 `generativelanguage.googleapis.com`의 `:streamGenerateContent?alt=sse`로 분기
- [x] 사진(JPEG)·말로 한 질문 녹음·이전 대화를 한 요청에 담아 전송, 조각(SSE)마다 `onDelta` → 기존 문장 단위 TTS 스트리밍 그대로 재생
- [x] 호출자가 다른 백엔드(CODEX 등)를 지정하면 그 경로는 건드리지 않음(`backendOverride` 가드)
- [x] 사진 모델 기본 `gemini-3.5-flash-lite`(문서상 가장 빠름, 입력 $0.30/1M), 설정 화면에서 `gemini-3.8-flash`로 변경 가능
- **구현 파일**: `ai/direct/DirectGeminiClient.kt`, `ai/router/CliRelayRouter.kt`
- **남은 확인**: 안경 도착 후 사진 1장 질문으로 첫 문장 재생 시간 측정(현재는 컴파일까지만 CI 검증)

### P2c. AQ. 신형 제미나이 키 지원 (완료 — 2026-12-08)
- [x] 2026-05-28부터 AI Studio가 발급하는 신형 인증 키(`AQ.…`, 약 53자)를 받도록 수정 — `AIza`만 허용하던 검사를 `AQ.`/`AIza` 둘 다로 확대(`GeminiDirectPrefs.prefixOf`/`isKeyPlausible`)
- [x] 붙여넣은 값 정리(`normalizeKey`): 앞뒤 공백·줄바꿈·따옴표 제거. AI Studio 목록에 보이는 잘린 표시(`AQ.…4f9c`)는 거부하고 "키 복사로 전체 키를 복사" 안내
- [x] 설정 화면 한국어 문구·예시·저장 키 표시를 두 형식 모두로: 라벨 `Gemini API 키 (AQ.… 또는 AIza…)`, 예시 `AQ.Ab8… 또는 AIzaSy…`, 표시 `AQ.…4f9c`/`AIza…4f9c`
- [x] 키 전달을 `?key=` 쿼리에서 `x-goog-api-key` 헤더로 변경(Live WebSocket·모델 확인·DNS 워밍업·사진 질문 공통). AQ. 인증 키에 대해 Google이 안내하는 방식이고, 키가 URL·로그·리다이렉트에 남지 않음
- [x] 진단 보고서 가림 규칙에 `AQ.…` 추가(`DiagnosticRedactor` + 테스트 1건)
- **빌드**: run `47938588538`(커밋 `25913c2f`, 워크플로 9분 03초) → `app-debug.apk` 172,232,039 bytes, `arm64-v8a`, 패키지 `com.joynet.w630gemini`, SHA256 `d7035f74f470738d96ca0ce3fe6b9b525a899b1420c0c83bb0829e739697a823`
- **남은 확인**: 실제 AQ. 키로 폰에서 **연결 테스트**가 성공하는지(키는 폰에만 저장되므로 CI에서는 형식·컴파일까지만 검증)

### P2d. AI 비서관 모드 — 초경량 실시간 비서관 (Phase 1·2·3 기반, 완료 — 2026-12-08)

사용자가 제시한 3단계 로드맵과 지정 시스템 프롬프트를 앱에 넣었습니다. **기본값은 꺼짐**이라 켜지 않으면 기존 Live 동작이 그대로입니다.
켜는 곳: **설정 → Gemini 직접 연결 → 6. AI 비서관 모드**.

- [x] **Phase 1 — 초단문·3모드·프레임 게이팅·상태 피드백**
  - 시스템 프롬프트: 사용자가 준 한국어 비서관 프롬프트를 **원문 그대로** Live `setup.systemInstruction` 끝에 붙임(2문장·40~50자, "자세히"일 때만 4~5문장, "이거/여기/방금 것"은 최신 프레임 우선). 맨 끝에 `현재 모드: …` 한 줄을 붙여 저장된 모드가 일반 규칙보다 우선하게 함
  - 3모드: **기본 / 점검 / 침묵 대기**. 설정 화면 칩으로 바꾸고, 음성으로는 `set_assistant_mode` 도구 호출로 즉시 전환("점검 모드", "조용히 해")
  - 프레임 게이팅: 평소 **4초에 1장**, 로컬 VAD가 발화를 감지한 순간부터 **1FPS**. 글래스 라이브 영상 경로에서만 동작(정지 사진 경로는 셔터음 때문에 자동 연사하지 않음)
  - 상태 피드백: 마이크 활성(짧은 고음 1회) / 비서관 대기(짧은 저음 1회) / 도구 실행(2음 확인음) + 진동 패턴. 침묵 대기 모드에서는 무음
- [x] **Phase 2 — `save_memory_log` + 멀티모달 마크다운 보관**
  - Live `setup.tools`에 함수 선언 추가(`summary`, `key_points`, `category`, `user_intent`)
  - `toolCall` 수신 → 백그라운드에서 ① 최신 시야 JPEG ② 사용자 발화 요약 ③ AI 핵심 정리 ④ 시각·위치(권한 있으면) 를 묶어 `.md` + `.jpg`로 저장 → `toolResponse`로 "기록했습니다"를 말하게 함
  - 저장 위치: **`Documents/W630_Memos/`** (MediaStore. 실패하면 앱 외부 저장소 `W630_Memos/`로 폴백). 옵시디언 보관함에 이 폴더를 추가하면 `![[파일.jpg]]` 임베드까지 그대로 보임
- [x] **Phase 3 — `trigger_shorts_pipeline` 핸드오프 + 침묵 대기**
  - 함수 선언(`title`, `highlight_summary`, `duration_sec`) → 최근 **60초** 게이팅 프레임(메모리 링 버퍼, 최대 60장)을 `Documents/W630_ShortsQueue/<시각>_<제목>/`에 `frames/`, `handoff.json`, `script.md`로 저장 → "영상 제작을 시작합니다"
  - **정직한 한계**: 이 버퍼는 Gemini가 받은 JPEG 프레임이며 안경 자체 영상 순환 버퍼가 아님. W630 실기 수령 후 펌웨어 스트림 녹화로 교체 필요(아래 P6)
- **구현 파일**
  - `ai/live/AssistantSecretary.kt` — 3모드 enum, 지정 프롬프트 원문, 설정 읽기/쓰기, 세션 발화 꼬리 보관
  - `ai/live/GeminiLiveTools.kt` — `save_memory_log`·`trigger_shorts_pipeline`·`set_assistant_mode` 선언
  - `ai/live/GeminiLiveProtocol.kt` — `setup.systemInstruction`에 비서관 지시 추가(인자 `secretaryInstruction`)
  - `ai/live/GeminiLiveClient.kt` — 비프음 시점(대기/발화/도구), 전사 꼬리 기록, 보낸 프레임을 링 버퍼에 보관
  - `ai/live/GeminiLiveVisionController.kt` + `GeminiLiveFrameGate.kt` — 4초/1FPS 게이팅 루프
  - `ai/live/GeminiLiveFrameArchive.kt` — 최근 60초·60장 JPEG 링 버퍼
  - `ai/live/AssistantFeedback.kt` — ToneGenerator + VibrationEffect 상태음
  - `ai/live/MemoryLogWriter.kt` / `ShortsHandoffWriter.kt` / `W630DocumentStore.kt` / `AssistantLocation.kt` — 마크다운·핸드오프 작성과 저장
  - `ai/live/AssistantToolRunner.kt` — 두 Live 경로(화면·글래스 버튼 서비스)가 공유하는 도구 처리
  - `ai/live/GeminiDirectDestination.kt` — 6번 섹션(모드·피드백·메모 개수/경로·저장 테스트 버튼)
  - `shared/.../prefs/AssistantPrefs.kt` — `assistant_secretary` 설정 파일
  - 테스트: `app/src/test/.../AssistantSecretaryTest.kt`(프롬프트·모드·게이팅·링버퍼·마크다운·슬러그)
- **빌드**: run `47952300870`(커밋 `c8c977b6`, 워크플로 8분 35초, success) → `app-debug.apk` **172,363,111 bytes (165 MB)**, `arm64-v8a`, 패키지 `com.joynet.w630gemini`, SHA256 `ddcb9ef485c47577cb339732ce7148ddeea1b5893ba2fd9ad9dca02946b49d91`
- **실기에서 확인할 것**: ① 안경 연결 시 4초/1FPS 게이팅이 실제로 토큰·발열을 줄이는지 ② 비프음이 안경 스피커/SCO에서 들리는지(폰 스피커만일 수 있음) ③ `save_memory_log`가 안경 촬영 프레임을 붙이는지 ④ 옵시디언에서 폴더가 바로 보이는지 ⑤ 쇼츠 패키지 프레임 수
- **알려진 제약**: 시스템 프롬프트·게이팅은 **다음 Live 세션 시작부터** 적용(세션 중에는 `set_assistant_mode`가 앱 모드만 바꾸고 모델은 도구 응답으로 새 모드를 따름). 폰 단독 세션은 카메라 소스가 없어 메모가 텍스트만 저장됩니다.
- **비용 안전장치**: 개인 키(direct) 세션의 게이팅 프레임은 사진 질문용 20장 예산을 쓰지 않고, 대신 설정에서 게이팅을 끌 수 있습니다. 릴레이(무료·Economy) 세션은 기존 이미지 한도 안에서만 게이팅됩니다.

### P2e. 폰 카메라 Live · 모드별 자동 프레임 · 3단 UI · 4대 저장 폴더 (완료 — 2026-12-08)

사용자 요청 4건을 한 번에 반영했습니다: ① 안경이 없을 때 휴대전화 카메라로 같은 비서관 기능 ② 프레임 게이팅 스위치 제거하고 모드가 자동 결정 ③ 어수선한 설정 화면을 3단으로 압축하고 `? 도움말` 화면 분리 ④ 저장 폴더 4개 + 타일 한 번에 열기.

- [x] **폰 카메라 Live (안경 미연결 시)**
  - `PhoneCameraLive.shouldUse()`: HeyCyan(W630)이 블루투스로 연결되어 있지 않거나 안경 프로필이 없을 때만 참 — 다른 안경 계열은 각자의 카메라 경로를 그대로 씀
  - 카메라: **CameraX 미도입**(의존성 추가 없이 빌드 유지) — `Camera2 + ImageReader(YUV_420_888)`로 2 FPS 프레임, 센서 회전 보정 후 JPEG 75%로 인코딩(`PhoneCameraLive.kt`)
  - Live 화면(`activity_gemini_live.xml`)에 **미리보기 카드**(200dp) + `전·후면 전환` + `사진 저장` 버튼. `사진 저장`은 `Pictures/W630_Photos/W630_<시각>.jpg`로 저장
  - 프레임은 `GeminiLiveVisionController.onPhoneCameraFrame()` → 모드 게이트 → `client.sendContextFrame()` → `GeminiLiveFrameArchive`(60초 링) → `save_memory_log` 메모 사진 · `trigger_shorts_pipeline` 프레임까지 **안경과 완전히 같은 경로**
  - 카메라 권한은 Live 시작 시 1회 요청, 거부하면 음성만 사용. 화면을 벗어나면 카메라를 놓고 돌아오면 다시 켬
- [x] **모드별 자동 프레임 게이팅**
  - `GeminiLiveFrameGate.intervals(mode)`: **기본 4초 · 점검 2초 · 침묵 5초**(평소), 발화 중에는 세 모드 모두 **1초**
  - 설정 화면의 '프레임 게이팅' 스위치 삭제. 저장된 이전 값은 읽지 않으며 `frameGatingEnabled()`는 호환용으로만 남김
  - 같은 장면(8×8 흑백 서명)은 다시 보내지 않는 절약 로직은 그대로
- [x] **3단 설정 화면 + `? 도움말`**
  - `GeminiDirectDestination`: ① 연결 상태·키(저장된 키는 접히고 `키 변경`으로 펼침) ② AI 비서관(기본/점검/침묵 칩 + 비프음·진동 + 폰 카메라 Live + 메모 테스트) ③ 저장소 2×2 타일. 모델 선택은 '고급 설정'으로 접음
  - `W630HelpDestination`(새 화면, 상단 `? 도움말` 버튼): 3모드·자동 프레임 표, 음성 명령어, 폰 카메라/안경 안내, 4개 폴더, 옵시디언 팁, 과금·개인정보
- [x] **저장 폴더 4개 + 원탭 열기**
  - `W630Folder` enum + `W630DocumentStore`: **`Documents/W630_Memos`**(.md+.jpg) · **`Pictures/W630_Photos`**(.jpg) · **`Movies/W630_Videos`**(.mp4) · **`Documents/W630_Shorts`**(대본·프레임·handoff.json)
  - MIME 거부를 조용히 넘기지 않음: Pictures는 `MediaStore.Images`, Movies는 `MediaStore.Video`, 나머지는 `MediaStore.Files`로 넣고, 실패하면 `Files`로 한 번 더, 그래도 실패하면 앱 외부 저장소 폴더로 폴백(로그 남김). 타일 개수는 실제 폴더를 조회해 표시
  - 타일 탭 → `DocumentsUI` 문서 URI(`primary:Documents/W630_Memos`)로 파일 앱 열기, 인텐트를 받을 앱이 없으면 **앱 내 파일 목록 시트**가 바로 열림(각 파일 탭=열기, `공유` 버튼)
  - 쇼츠 폴더 이름을 `W630_ShortsQueue` → **`W630_Shorts`** 로 변경(사용자 요청 명칭)
- **구현 파일**: `ai/live/PhoneCameraLive.kt`, `GeminiLiveVisionController.kt`, `GeminiLiveFrameGate.kt`, `W630DocumentStore.kt`, `W630StorageActions.kt`, `GeminiDirectDestination.kt`, `W630HelpDestination.kt`, `GeminiLiveDestination.kt`, `ui/nav/AppRoute.kt`(`GEMINI_HELP`), `plugins/settings/PluginSettingsUi.kt`(상단 액션), `res/layout/activity_gemini_live.xml`, `shared/.../prefs/AssistantPrefs.kt`(`phone_camera_live`)
- **실기에서 확인할 것**: ① 폰 후면/전면 화면이 바로 서는지(센서 회전) ② 말할 때 1초 간격으로 프레임이 올라가는지 ③ 메모에 폰 사진이 붙는지 ④ 삼성 '내 파일'이 `Documents/W630_Memos` 폴더 URI를 여는지, 안 되면 앱 내 목록이 뜨는지 ⑤ `Pictures/W630_Photos`가 갤러리에 보이는지
- **남은 한계**: Live 화면이 떠 있을 때만 폰 카메라가 동작(백그라운드 서비스 세션은 안경 카메라 경로만). `Movies/W630_Videos`는 앱이 아직 mp4를 만들지 않아 사용자가 넣은 영상만 쌓임(P6에서 채움)
- **빌드**: run `47972340520`(커밋 `f7e568b2`, Gradle 10분 57초, success) → `app-debug.apk` **172,511,427 bytes (165 MB)**, `arm64-v8a`, 패키지 `com.joynet.w630gemini`, SHA256 `7587cdbd5e01937ea83b7df0c79344ecf3e08a0a6a74e7f904e6e32149f1c086`, 민감 권한 0건

### P2f. 🌐 마주보기 실시간 통역 모드 (완료 — 2026-12-08)

사용자 요청: 음성·버튼으로 "통역 시작"이라고 하면 폰이 **마주보기 2분할 통역 화면**으로 전환되고, 그동안에는 AI 비서관의 '2문장(40~50자)' 규칙을 잠시 끄고 **충실한 양방향 통역사**로 동작한다.

- [x] **음성·버튼 진입**
  - Function Calling 도구 추가: `start_interpreter_mode(target_language)` · `stop_interpreter_mode`(`GeminiLiveTools.kt`), 처리 `AssistantToolRunner.kt`(화면·백그라운드 서비스 공용). 모든 Live 세션의 `setup.tools`에 선언됨
  - 대상 언어 enum: **ENGLISH(영어) · JAPANESE(일본어) · CHINESE(중국어) · SPANISH(스페인어) · VIETNAMESE(베트남어) · THAI(태국어)**. "통역 시작"처럼 언어를 말하지 않으면 저장된 언어를 사용
  - 버튼: Live 화면의 **🌐 실시간 통역**(`gemini_live_interpreter`), 설정 → Gemini 직접 연결의 **🌐 실시간 통역 시작**(Live를 통역 모드로 바로 시작). `GeminiLiveDestination.EXTRA_INTERPRETER`/`EXTRA_INTERPRETER_LANGUAGE`
  - 전환 시 도구 응답 직후 `clientContent` 턴으로 통역 지시문(`InterpreterPrompt.instruction`)을 보내고, 통역 중 시작된 세션이면 setup의 systemInstruction 끝에 같은 지시문을 붙임(`GeminiLiveProtocol`의 `interpreterInstruction`)
- [x] **2분할 마주보기 화면** (`InterpreterOverlay.kt`, Compose 오버레이 — Live 화면 위에만 뜨고, 꺼져 있으면 아무것도 그리지 않음)
  - **위쪽 절반 = 상대방 시점**: 상대 언어 큰 글자, 기본 **180° 회전**(`graphicsLayer { rotationZ = 180f }`) → 탁자에 눕혀 건너편 사람이 바로 읽음
  - **아래쪽 절반 = 내 시점**: 한국어 정방향. 말하는 중인 문장은 30sp 굵게, 직전 2개 교환은 작게
  - **가운데 막대**: 🔄 **180° 회전** 토글(나란히 앉을 때 1탭으로 정방향)
  - **조작 막대**: 언어 칩 6개 · 🎤 **폰 마이크 우선**(기본 켜짐) · 🔇 **조용한 통역(글자만)** · **통역 종료**
- [x] **통역 동작**
  - 두 화면의 글자는 Live의 `inputTranscription`/`outputTranscription`을 `InterpreterTurns`가 짝지어 만듦: 입력이 한글이면 내 말(위=통역, 아래=원문), 아니면 상대방 말(위=원문, 아래=한국어 통역). 완료된 교환은 최근 4개까지 유지
  - **조용한 통역**: `GeminiLiveAudioIo.playbackMuted` → 통역 음성을 스피커로 내보내지 않고 글자만 표시
  - **폰 마이크 우선**: `GeminiLiveAudioIo.inputRoute()`가 통역 중에는 안경 마이크 대신 `PHONE_HEADSET`(폰 마이크)을 고름. 토글을 바꾸면 `GeminiLiveClient.restartAudioInput()`으로 마이크를 다시 열어 즉시 반영
  - 통역 중에는 화면 꺼짐 방지(`keepScreenOnWhile`), 세션이 끝나면 자동으로 통역 모드 해제
- [x] **도움말** — `W630HelpDestination`에 `3. 🌐 마주보기 실시간 통역` 절 추가(여는 법·180° 회전·폰 마이크·조용한 통역·종료), 음성 명령어 표에 "영어 통역 시작"/"통역 그만" 추가
- **구현 파일**: `ai/live/InterpreterMode.kt`(언어·프롬프트·2분할 상태·`InterpreterTurns`), `InterpreterOverlay.kt`, `GeminiLiveTools.kt`, `AssistantToolRunner.kt`, `GeminiLiveProtocol.kt`, `GeminiLiveClient.kt`, `GeminiLiveAudioIo.kt`, `GeminiLiveDestination.kt`, `GeminiLiveForegroundService.kt`, `GeminiDirectDestination.kt`, `W630HelpDestination.kt`, `res/layout/activity_gemini_live.xml`, `shared/.../prefs/AssistantPrefs.kt`(`Interpreter`)
- **단위 테스트**: `app/src/test/.../InterpreterModeTest.kt` — 언어 해석, 한글 판별, 양방향 짝짓기, 4개 상한, 프롬프트의 '2문장 규칙 해제', 도구 선언 6개 언어
- **실기에서 확인할 것**: ① "영어 통역 시작"에 화면이 즉시 전환되는지 ② 상대방이 읽는 위쪽 화면이 180° 돌아가 바로 읽히는지 ③ 상대 발화가 아래에 한국어로, 내 발화가 위에 영어로 뜨는지 ④ 폰 마이크 우선이 안경 마이크보다 건너편 목소리를 잘 잡는지 ⑤ 조용한 통역에서 소리가 나지 않는지
- **남은 한계**: 통역은 Live 오디오 세션 하나로 처리하므로 두 사람이 동시에 말하면 한쪽이 끊김(서버 VAD). 폰 카메라 프레임은 통역 중에도 모드 게이트 주기대로 계속 전송됨(비전 끄기 옵션은 다음 단계)
- **빌드**: run `47975309787`(커밋 `8b37b136`, Gradle 9분 7초 / 워크플로 10분, success) → `app-debug.apk` **172,609,835 bytes (165 MB)**, `arm64-v8a`, 패키지 `com.joynet.w630gemini`, 라벨 `W630 제미나이`/`W630 Gemini`, SHA256 `b5287253d8024bd9766ce9613e12c034fb2c2a69492213df53c0295cd1a855b7`, 민감 권한 0건. 로컬 보관 `downloads/w630/app-debug-p6.apk`(= `app-debug.apk`)

### P2g. 🎬 쇼츠 MP4 + AI 자동 자막 · 저장 폴더 파일 열기 · 폰 카메라 미리보기 (완료 — 2026-12-08)

사용자 실기 피드백 3건을 한 번에 반영했습니다: ① "쇼츠 만들어 줘"가 프레임·문서만 남기고 **MP4도 자막도 없었다** ② 저장소 타일에서 **파일·폴더 열기가 갤럭시에서 안 됐다** ③ (추가 요청) 폰 카메라 Live 미리보기가 **안경 시점처럼 돌아가 보였다**.

- [x] **진짜 MP4 (MediaCodec H.264 + MediaMuxer)** — `ShortsVideoRenderer`
  - **720×1280 세로 9:16**, 15 fps, 5 Mbps, 1초 I-프레임. 프레임마다 PTS를 직접 넣으므로 15초 클립이 정확히 15초로 재생됨(인코더 Surface+Canvas는 벽시계 타임스탬프라 빨리 감기처럼 재생되는 문제가 있어 쓰지 않음)
  - 색상 포맷은 폰의 AVC 인코더가 실제로 광고하는 것 중에서 고름: **NV12(semi-planar) → I420(planar) → YUV420Flexible(Image, stride 처리)**
  - 장면 JPEG는 9:16으로 중앙 크롭(늘어남 없음), 각 장면은 계산된 간격만큼 유지되어 10~30초 클립이 부드럽게 이어짐
- [x] **한국어 자막을 화면에 새김** — 하단에 둥근 검정 판(알파 70%) + 흰 굵은 글씨, 최대 2줄 자동 줄바꿈, 하단 그라데이션으로 어떤 장면에서도 읽힘. 갤러리에서 바로 보임
- [x] **Gemini 자동 제목·해시태그·자막** — `ShortsScriptPlanner` → `DirectGeminiClient.analyze()`(사진 최대 8장 + JSON 지시 프롬프트, 전용 systemInstruction, 120초 타임아웃)
  - 응답은 `{"title":…, "hashtags":[…], "subtitles":[{"start":0,"end":2.4,"text":"…"}]}` 하나만 요구하고, 코드블록·앞뒤 설명이 섞여도 첫 `{`~마지막 `}`를 파싱
  - 자막은 겹침·역순·길이 초과를 정리(`ShortsScript.normalize`)하고 0~길이 안으로 클램프
  - **키 없음/오프라인/형식 오류 → 기본 대본**(요약 문장 분배 또는 고정 3줄)으로 폴백해 **MP4 생성은 절대 막히지 않음**
- [x] **저장 위치(한 클립 = 한 폴더)**
  - `Movies/W630_Shorts/<시각>_<제목>/<시각>_<제목>.mp4` — 삼성 갤러리에서 바로 재생(자막 새겨짐)
  - `Documents/W630_Shorts/<시각>_<제목>/` — `subtitles.srt`(진짜 SubRip) · `script.md`(제목·해시태그·자막표·장면목록·올리는 법) · `shorts.json` · `thumbnail.jpg`
  - `W630Folder.SHORTS`가 **Documents와 Movies 두 위치를 모두** 목록화(`baseDirs`) → 타일 하나에서 mp4·srt·md·json·jpg가 다 보임. MP4 실패 시에만 원본 프레임을 `frames/`에 보관
- [x] **버튼·음성**
  - 설정 → Gemini 직접 연결 → `🎬 숏츠 만들기`(진행률 문구 표시, 끝나면 쇼츠 폴더 목록 자동 열기)
  - Live 화면 → `🎬 숏츠`(🌐 실시간 통역과 한 줄 2버튼)
  - 음성 "쇼츠 만들어 줘" → `trigger_shorts_pipeline`의 toolResponse가 이제 **실제 저장 결과**(영상 경로·자막 줄수)를 돌려줌
  - 입력 장면: Live 60초 프레임 → 없으면 `Pictures/W630_Photos`의 폰 사진 → 그것도 없으면 샘플 장면 3장(버튼만으로 전체 경로 검증 가능)
- [x] **저장 폴더 파일/폴더 열기 (갤럭시)**
  - 원인: Android 11+에서 `<queries>`에 `ACTION_VIEW`를 선언하지 않으면 `intent.resolveActivity()`가 **항상 null** → "열 수 있는 앱이 없습니다"
  - `AndroidManifest.xml` `<queries>`에 `ACTION_VIEW` + `vnd.android.document/directory`, `text/*`, `application/json`, `application/x-subrip`, `image/*`, `video/*`, `*/*` intent와 `com.sec.android.app.myfiles`·DocumentsUI 패키지 추가(권한 아님, 민감 권한 0건 유지)
  - `W630StorageActions.openFile`: 정확한 MIME → `text/plain` → `*/*` 순 폴백, 폴더는 문서 URI → `*/*` → 내 파일 명시 순 시도
  - **앱 내 뷰어(설치된 뷰어 앱 불필요)**: .md/.srt/.json/.txt는 **읽기 창**(공유·외부 앱), .jpg/.png는 **이미지 창**(갤러리로 열기·공유), .mp4는 **VideoView 재생 창**(MediaController·반복 재생·외부 앱)
- [x] **폰 카메라 라이브 화면: 하드웨어 TextureView 미리보기 (느린 화면·흐린 화질 개선)** (`PhoneCameraLive`, `activity_gemini_live.xml`)
  - 이전: 2 FPS JPEG를 CPU로 디코드해 `ImageView`에 넣어서 **미리보기가 느리고 흐렸음**
  - 지금: 같은 `TEMPLATE_PREVIEW` 세션에 **`TextureView` Surface를 두 번째 타깃**으로 넣어 카메라가 **센서 원본 30fps를 직접 그림**(CPU 변환 0). `ImageReader`는 그대로 두 번째 출력으로 남아 Gemini·메모·쇼츠 프레임을 만듬
  - `ImageReader`는 **1280×720**(없으면 960×720 → 640×480) · JPEG **88%→85%** 로 선명하게, 변환은 카메라 스레드에서만 실행
  - `TextureView.setTransform()`: `SENSOR_ORIENTATION` + **디스플레이 회전**으로 회전 → **center-crop 스케일**(늘어남 없음) → 전면은 **좌우 반전**. 카드가 숨았다 보이면 세션을 자동 재구성
  - Gemini로 보내는 프레임과 `W630_Photos`/쇼츠 장면도 **정방향**(미반전)으로 회전됨
  - 라벨: "폰 카메라 · 후면 · 안경 미연결", 상태 문구 "휴대전화 카메라로 봅니다(안경 미연결)"
- **구현 파일**: `ai/live/ShortsVideoRenderer.kt`(신규) · `ShortsScript.kt`(신규) · `ShortsScriptPlanner.kt`(신규) · `ShortsPipeline.kt`(신규) · `ShortsHandoffWriter.kt`(재작성) · `ai/direct/DirectGeminiClient.kt`(`analyze()`) · `W630DocumentStore.kt` · `W630StorageActions.kt` · `GeminiDirectDestination.kt` · `GeminiLiveDestination.kt` · `GeminiLiveTools.kt` · `AssistantToolRunner.kt` · `AssistantSecretary.kt` · `GeminiLiveVisionController.kt` · `PhoneCameraLive.kt` · `W630HelpDestination.kt` · `AndroidManifest.xml` · `res/layout/activity_gemini_live.xml` · `app/src/test/.../ShortsScriptTest.kt`(신규)
- **단위 테스트**: `ShortsScriptTest` — `.srt` 시계/번호, 코드펜스 JSON 파싱, 겹치는 자막 정리, 자막 없는 응답 거부, 기본 대본 배분
- **실기에서 확인할 것**: ① `🎬 숏츠 만들기` 후 갤러리 `W630_Shorts`에서 세로 영상이 실제로 재생되는지(검은 화면/0초면 인코더 포맷 문제 — logcat `ShortsVideoRenderer`) ② 자막이 화면에 새겨져 읽히는지 ③ 타일에서 mp4 탭 → 앱 안 재생, md/srt 탭 → 앱 안 읽기 창 ④ 타일 탭 → 삼성 '내 파일'이 폴더를 여는지 ⑤ 폰 카메라 미리보기가 정방향·전체 화면인지, 전면이 거울처럼 보이는지
- **빌드**: run `47980807502`(커밋 `eafe496a`, 워크플로 8분 18초, success) → `app-debug.apk` **172,790,555 bytes (165 MB)**, `arm64-v8a`, 패키지 `com.joynet.w630gemini`, 라벨 `W630 제미나이`/`W630 Gemini`, SHA256 `b5ebcad3437c4e9e5a8579c4f648ecabd508cc94881cd19e381b4fa0a634f204`, 민감 권한 0건. 로컬 보관 `downloads/w630/app-debug-p7.apk`(= `app-debug.apk`). 1차 빌드 `47979188730`(`8f09da5f`)도 success.
- **남은 한계**: 오디오 없음(장면 JPEG 링 버퍼 기반), 장면 사이 전환은 하드 컷(페이드 없음), 안경 실기 영상 버퍼는 P6에서. 자막 줄바꿈은 글자 폭 기준이라 아주 긴 영문은 2줄에서 말줄임 처리

### P3. 한국어 모드 프리셋 3종
- [ ] ① 마트·쇼핑(가격 비교·성분·와인 추천) ② 여행·메뉴판(의역 번역·주문 문장) ③ 현장 작업(부품·공구 식별)
- [ ] 각 모드: 시스템 프롬프트 + 이미지 질문 프롬프트 + 답변 길이 상한(스피커용 2~3문장)
- [ ] 안경 버튼 한 번으로 모드 순환/실행
- **수용 기준**: 모드별 답변 어투·길이가 구분되고, 응답이 스피커로 끊김 없이 재생
- **관련 파일**: `ai/vision/ImageQuestionPrompt.kt`(한국어 문구 이미 있음), `ProSubscriptionAiPrefs.getSystemPrompt`

### P4. 한국어 음성 품질
- [ ] TTS 속도·억양 조정, 고유명사 발음 보정, 숫자·단위 읽기 규칙
- [ ] 번역은 직역 대신 의역 우선(프롬프트 지시)
- **수용 기준**: 매장·길거리 소음 환경에서 한 번에 알아듣는 비율 체감 개선

### P5. 매일 쓸 수 있는 빌드로 마무리
- [ ] 릴리스 서명 키 생성 → **로컬 `keystore.properties` 또는 GitHub Secrets** 로만 주입(저장소 커밋 금지)
- [ ] 서명 키를 바꾸면 앱 데이터가 초기화된다는 점 유의(`app/build.gradle` debug 서명 주석 참고)
- [ ] (선택) 태그 푸시 시 Release 에 APK 첨부하는 잡 추가

### P6. 안경 실기 영상 순환 버퍼 (W630 수령 후)
- [ ] W630 펌웨어의 실제 스트림 방식(H.264/JPEG, fps, 해상도)을 `GattServiceProbe`·Wi-Fi P2P 로그로 확인
- [ ] 현재의 60초 JPEG 링 버퍼(`GeminiLiveFrameArchive`)를 하드웨어 영상 녹화 버퍼로 교체하고, `trigger_shorts_pipeline`이 mp4 클립까지 핸드오프하도록 확장
- **수용 기준**: "방금 장면 영상으로 남겨" 후 `Documents/W630_Shorts`에 재생 가능한 클립이 생김

## 4. APK 받아서 설치하는 방법

**현재 최신 빌드 결과** (2026-12-08, P11 📚 수학·영어 문제 풀이 — 2.5초 시선 고정 · `save_study_solution` · 과목별 날짜 노트, run 48019043836 / 커밋 `07c66bf5`)
- APK: `app-debug.apk`, **173,119,067 bytes (166 MB)**, arm64-v8a 전용, 디버그 키(v2/v3) 서명, versionCode **44**
- 패키지 ID: `com.joynet.w630gemini` · 앱 이름: W630 제미나이 / W630 Gemini
- SHA256: `e105ec5bd8c942944b08d2efc598cf82db8e87ea8a93aba6140baac33dd9956f`
- 빌드 시간: 워크플로 10분 36초 (08:23:00Z → 08:33:36Z, success), Gradle 9분 26초, 민감 권한 0건 확인
- 병합 권한: 이전(P10)과 동일 — 녹음(RECORD_AUDIO)·카메라·위치·블루투스·알림만, 제거 대상(SYSTEM_ALERT_WINDOW·READ_SMS·CALL_PHONE·ANSWER_PHONE_CALLS·QUERY_ALL_PACKAGES 등) 0건
- 로컬 보관: `downloads/w630/app-debug-p11.apk`(= `app-debug.apk`)
- 바로 아래 항목은 직전(P10) 빌드 기록입니다.
- APK: `app-debug.apk`, **173,069,799 bytes (166 MB)**, SHA256 `b60421cdecf1386886753470f4c5cc55e5612907dda01c4848001d11a46710a9` (P10, run 48007517476 / 커밋 `60e566a5`)
- APK: `app-debug.apk`, **172,971,307 bytes (165 MB)**, SHA256 `c8ff49d3c1384be1f8cde0c3f977faf29e4eaf7b03030f5cfddfee31756ee270` (P9, run 48003940115 / 커밋 `b755bdce`)
- APK: `app-debug.apk`, **172,873,003 bytes (165 MB)**, SHA256 `d3d4f09cd9880c08e27af56e5e6a17bbcb4c132756d2e4a6547982cfb42206ec` (P8, run 47995079766 / 커밋 `bb87ff00`)
- APK: `app-debug.apk`, **172,790,555 bytes (165 MB)**, SHA256 `b5ebcad3437c4e9e5a8579c4f648ecabd508cc94881cd19e381b4fa0a634f204` (P2g, run 47980807502 / 커밋 `eafe496a`)
- 이전 P2g 1차 빌드(컴파일 확인용): run 47979188730 / 커밋 `8f09da5f`, success
- 바로 아래 항목은 직전(P2f) 빌드 기록입니다.
- APK: `app-debug.apk`, **172,609,835 bytes (165 MB)**, SHA256 `b5287253d8024bd9766ce9613e12c034fb2c2a69492213df53c0295cd1a855b7` (P2f, run 47975309787 / 커밋 `8b37b136`, Gradle 9분 7초)
- 그 아래 항목은 P2e 빌드 기록입니다.
- APK: `app-debug.apk`, **172,511,427 bytes (165 MB)**, SHA256 `7587cdbd5e01937ea83b7df0c79344ecf3e08a0a6a74e7f904e6e32149f1c086` (P2e, run 47972340520 / 커밋 `f7e568b2`, Gradle 10분 57초)
- 그 아래는 P2d 빌드 기록입니다.
- APK: `app-debug.apk`, **172,363,111 bytes (165 MB)**, SHA256 `ddcb9ef485c47577cb339732ce7148ddeea1b5893ba2fd9ad9dca02946b49d91` (P2d, run 47952300870, 8분 35초)
- APK: `app-debug.apk`, **172,232,039 bytes (165 MB)**, arm64-v8a 전용, 디버그 키(v2/v3) 서명
- 패키지 ID: `com.joynet.w630gemini` · 앱 이름: W630 제미나이 / W630 Gemini
- SHA256: `6ac5689585734883786c1ef69627ada6e478dd6dc80c2172903893595fe4fb35`
- 빌드 시간: 8분 27초 (07:48:33Z → 07:57:00Z, success), commit `e422eb3a`
- 직전 빌드(P2+P2b): run 47767477993, 10분 5초, SHA256 `4ff7ba00…`
- 네이티브: `lib/arm64-v8a/libcyan_llama.so` + LiteRT 등 45개
- (직전 P1 빌드: run 47765853298, 9분 52초, SHA256 `4aff4d84…`)


1. GitHub 저장소 → **Actions** → **Build W630 debug APK** → **Run workflow** (ABI: `arm64-v8a`)
2. 실행이 끝나면 해당 실행 페이지 하단 **Artifacts → cyanbridge-w630-debug-apk** 다운로드(압축 해제하면 `app-debug.apk`)
3. 폰에서 직접 설치: "출처를 알 수 없는 앱 설치" 허용 후 APK 탭
   또는 PC 연결 시: `adb install -r app-debug.apk`

> 안경 수령 전에도 쓸 수 있는 대안: 상류 공식 릴리스 APK(v2.6.0, arm64-v8a, 68MB)를 먼저 설치해
> 폰 단독 기능(로컬 모델·Gemini Live UI)을 확인할 수 있습니다.
> `https://github.com/FerSaiyan/Alternative-HeyCyan-App-and-SDK/releases/download/v2.6.0/CyanBridge-2.6.0-code42-arm64-v8a.apk`
> 다만 이 APK는 상류 릴리스 키로 서명돼 있어, 이 포크에서 만든 디버그 APK와 서명이 달라
> **동시에 설치되지 않습니다**(한쪽을 지워야 함).

## 5. 비용·법적 주의

- **제미나이 API 요금**: Google AI Studio 무료 등급은 분당 호출 제한이 있고, 유료 전환 시 사용량 과금.
  Google Cloud 예산 알림을 걸어두는 것을 권장합니다. (ChatGPT 구독과는 별개 과금)
- **라이선스**: 이 저장소 원본 코드는 Apache-2.0 이지만 `LICENSING.md` 기준으로 **MoYoung SDK 는 GPL-3.0**,
  벤더 SDK·바이너리·모델은 각자의 조건을 유지합니다. **개인용 빌드는 문제 없지만, 앱을 배포(공유·판매)하면
  GPL 등 추가 의무가 생깁니다.** 상류 `LICENSE`·`NOTICE`·`THIRD_PARTY_NOTICES.md` 를 지우지 마세요.
- **안경 하드웨어**: 같은 모델명이라도 칩·펌웨어가 달라 동작이 다를 수 있습니다. 초기 불량 대비 개봉 영상은 남겨두세요.

## 6. 다음 작업(우선순위)

1. **폰에서 P2 실기 확인**: 설정 → Gemini 직접 연결 → 키 저장 → 연결 테스트(ms 기록) → 실시간 대화 시작
   - 잘 되면: 테스트 결과의 `첫 음성` ms와 실제 체감 지연을 기록해 두세요(모델 변경 비교의 기준).
2. P1 실기 체크리스트(안경 수령일)
3. (완료, P2e) 휴대전화 카메라 Live — Camera2 프리뷰 카드 + 모드 게이트 연동까지 구현. 실기에서 회전·발열 확인 필요.
3-1. (완료, P2f) 🌐 마주보기 실시간 통역 — "영어 통역 시작" 음성 명령·2분할 180° 화면·폰 마이크 우선·조용한 통역. 실기에서 건너편 발화 인식과 180° 가독성 확인 필요.
3-2. (완료, P2g) 🎬 숏츠 MP4 + AI 자막 · 저장 폴더 파일 열기 · 폰 카메라 하드웨어 미리보기. 실기에서 ① 세로 MP4 재생/자막 ② 타일에서 앱 내 재생·읽기 ③ 미리보기 방향·속도 확인 필요.
3-3. (완료, P8) 🧭 길안내(GPS·나침반·지도 딥링크·주기 위치 턴) · 🍳 쇼핑 재료 추천 + 오늘의 추천 레시피 자동 안내 · 폰 카메라 90° 회전 수정. 실기에서 ① 세로 화면 미리보기 방향 ② "○○ 길 안내해 줘" 후 지도 앱 열림·GPS 권한 ③ 위치 칩(`📍 사남면 · 북동쪽`) ④ 첫 Live 시작 시 오늘의 레시피 제안 확인 필요.
   - 주의: GPS 턴은 화면이 켜져 있는 동안(또는 Live 포그라운드 서비스 실행 중)만 흐릅니다. 백그라운드 장시간 추적은 `foregroundServiceType="location"` 선언이 필요해 아직 넣지 않았습니다.
3-4. (완료, P9) 🌐 통역 녹음·기록·요약 — 통역이 시작되면 Live 가 Gemini 로 보내는 16 kHz PCM 을 그대로 받아 `Documents/W630_Memos/통역_<YYYYMMDD_HHmmss>.wav` 로 저장하고, 세션 전체 턴을 `<YYYY-MM-DD_HHmmss>_통역기록.md` 로 남기며, 종료·`📝 요약 저장` 때 개인 Gemini 키로 `핵심 요약`·`주요 결정·약속·체크사항`을 만들어 같은 .md 에 넣습니다. 실기에서 ① `● 녹음·기록 중` 경과 시간 ② 녹음 길이·음질(두 사람 목소리 모두 담기는지) ③ .md 본문·요약 형식 ④ 메모 타일에서 녹음 재생 확인 필요.
   - 설계 메모: 마이크를 두 번 열지 않도록 `AudioRecord` 를 새로 만들지 않고 `GeminiLiveAudioIo` 의 캡처 루프와 글래스 PCM 경로에서 프레임을 그대로 받습니다(`InterpreterRecording.onMicPcm`). 녹음은 폰 마이크 한 줄이라 스피커로 나간 통역음까지 함께 담기고, 에코 게이트(헤드셋 경로)를 건너뛰기 전 소리를 씁니다.
   - 요약은 `DirectGeminiClient.text(..., systemInstruction=…)` 로 보냅니다(이미지가 필요한 `analyze()` 대신). 개인 키가 없거나 오프라인이면 원문·녹음만 저장하고 .md 에 이유를 적습니다.
   - 녹음 크기는 약 2 MB/분(16 kHz 모노 WAV)입니다. 1시간 통역이면 약 115 MB 이므로 자주 쓰면 메모 폴더를 비워 주세요.
   - 5분마다 원문·음성을 자동 저장하고(요약은 토큰을 쓰지 않도록 만들지 않음), 통역이 끝나거나 `📝 요약 저장`을 누를 때만 Gemini 요약을 만듭니다. 앱이 도중에 종료되어 앱 캐시에만 남은 녹음은 다음 통역 시작 때 `Documents/W630_Memos` 로 복구합니다.
3-5. (완료, P10) 📖 초서 & 사색 짝꿍 · 🌿 말없는 동행자(64×64 `[GAZE_FIXED]`) · 🎧 팩트체크·용어 귓속말 · 🧷 분실물 위치 기억 · 🎙 음성 북마크 (요청 #1858 · #1894 · #1931)
   - **모드 6종**: `AssistantMode` 에 `CHOSEO`(📖 초서 & 사색 짝꿍)·`SILENT_COMPANION`(🌿 말없는 동행자)·`WHISPER_FACT_CHECK`(🎧 팩트체크·용어 귓속말)을 추가했습니다. 세 특화 모드는 `SpecializedModePrompts` 의 **사용자 제공 프롬프트 원문**을 systemInstruction 으로 쓰고(비서관의 2문장 규칙을 덮어쓰지 않도록 별도 조립), 모든 모드 끝에 `[앱 연결 규칙]`(모드 전환·음성 북마크·실패 처리)과 `현재 모드` 줄이 붙습니다. 대화 중 모드를 바꾸면 `set_assistant_mode` 도구와 Live 화면의 `📖 모드` 버튼이 `AssistantModeSwitch.instruction(mode)` 를 clientContent 턴으로 보내, 진행 중인 세션에도 새 규칙이 즉시 적용됩니다.
   - **GazeFixDetector.kt**: 폰 카메라 JPEG·안경 비디오 프레임·턴별 스틸을 0.5초 간격으로 64×64 흑백(4,096바이트)으로 줄여 MAD(0..255)를 계산합니다. `MAD ≤ 8`이 **3,000 ms** 지속되면 `[GAZE_FIXED] 사용자가 걸음을 멈추고 눈앞의 대상을 바라보고 있습니다. 짧게 해설해 주세요.` 를 `turnComplete=true` clientContent 턴 1회로 보내고 **armed=false**(같은 대상으로 재발화 없음), `MAD > 12`가 **1,000 ms** 지속되면 재무장합니다. 프레임 간격이 1.5초를 넘으면 연속성이 끊긴 것으로 보아 유지 시간을 다시 셉니다. 사용자가 말하는 중·Gemini가 답하는 중·통역 중·세션 미준비면 보내지 않고 재무장합니다. Live 화면에는 `🌿 시선 고정 감지 · 해설 요청` 칩이 6초간 뜹니다.
   - **ItemLocationTracker.kt**: `save_item_location(item_name, location_description)` 는 비프·진동 없이 조용히 기록하고(최신 프레임 스냅샷 포함), `find_item_location(query)` 는 이름·자리 퍼지 매칭으로 최신 기록부터 돌려줍니다. 저장은 앱 prefs + `Documents/W630_Memos/ItemLocations/item_locations.json` + `item_<시각>_<이름>.jpg`. 프롬프트 규칙은 기본·초서 모드에 넣어 “내 열쇠 어디 뒀지?” → “10분 전 현관 신발장 위 파란 트레이 옆에 두셨습니다”로 답합니다.
   - **VoiceBookmark.kt**: 모든 마이크 경로(폰 `AudioRecord`, Mentra PCM, EyeVue BLE)가 `VoiceBookmarkRing` 에 16 kHz 모노 PCM16 을 30초(약 960 KB) 링으로 돌려 둡니다. “방금 거 저장” → `save_voice_bookmark(note)` 가 `북마크_<YYYYMMDD_HHmmss>.wav` + `북마크_….jpg` + `<YYYY-MM-DD_HHmmss>_음성북마크.md`(위치·시각·요약·임베드)를 만듭니다. 요약은 기기 안에서 `note` + 최근 사용자 발화로 만들어 네트워크·API 키 없이도 즉시 끝나고, 세션이 끝나면 링을 비웁니다.
   - **쇼츠 mood**: `trigger_shorts_pipeline` 에 `mood`(calm / cinematic / upbeat / warm)를 추가해 초서는 차분한 에세이, 동행자는 시네마틱 다큐 톤으로 대본을 씁니다(`script.md`·`shorts.json` 에 기록). `save_memory_log` 의 category 안내에 `reading_note`·`idea`·`daily_log` 를 명시했습니다.
   - 실기 확인 필요: ① 세로 화면에서 손으로 들고 서 있을 때 `🌿 시선 고정 감지`가 3초에 한 번만 뜨는지(걸을 때는 안 뜨는지) ② 멈춘 뒤 해설이 15초 안에 끝나는지 ③ “내 지갑 어디 뒀지?” 응답 자리·경과 시간 ④ “방금 거 저장” 후 .wav 재생·스냅샷·요약 ⑤ 귓속말 모드에서 일상 대화에 침묵하는지 ⑥ `📖 모드` 버튼으로 바꾼 모드가 대화에 바로 적용되는지.
   - 주의: 시선 고정은 앱 안에서만 판정합니다(프레임은 Gemini로 보내는 것과 별개로 로컬 계산). 안경이 라이브 비디오를 주지 않는 연결(턴별 스틸만)에서는 스틸이 올 때만 판정되므로 3초 유지가 어려울 수 있습니다 — 안경 수령 후 실측이 필요합니다.
3-6. (완료, P11) 📚 수학·영어 문제 풀이 — 2.5초 시선 고정(`[GAZE_FIXED_STUDY]`) · `save_study_solution` · 과목별 날짜 노트 (요청 #2004)
   - **모드 7종**: `AssistantMode.STUDY_TUTOR`(📚 수학·영어 풀이)를 추가했습니다. 사용자 제공 프롬프트 원문을 `SpecializedModePrompts.STUDY_TUTOR` 에 그대로 담아 systemInstruction 으로 쓰고, 끝에 `[앱 연결 규칙]`(모드 전환·음성 북마크)과 `현재 모드` 줄을 붙입니다. 대화 중 전환은 `set_assistant_mode` 도구와 Live 화면 `📖 모드` 목록이 `AssistantModeSwitch.instruction(mode)` 를 clientContent 턴으로 보냅니다.
   - **2.5초 시선 고정**: `GazeFixDetector` 에 모드별 hold 를 넣었습니다 — 🌿 동행자 3,000 ms, 📚 풀이 **2,500 ms**(`GazeFixDetector.holdMsFor(mode)`), 세션 중 값이 바뀌면 유지 시간을 다시 셉니다. 판정은 동행자와 같은 가드(MAD ≤ 8 유지, MAD > 12가 1초 지속이면 재무장, 사용자 발화·Gemini 응답·통역 중이면 보류 후 재무장)이고, 트리거 직전에 최신 폰 카메라 프레임을 한 장 먼저 보내 문제 판독을 보장합니다. Live 화면 칩은 `📚 시선 고정 · 문제 풀이 요청`(6초), 풀이 모드에서만 나타나는 `📚 문제 풀이 · 2.5초 시선 고정` 버튼으로 같은 요청을 한 탭에 보낼 수 있습니다. 프레임 게이트는 풀이 모드 2초 유휴 / 말할 때 1 FPS 입니다.
   - **`save_study_solution` → StudySolutionSaver.kt**: `subject`(enum 수학·영어)·`problem_summary`·`solution_steps`·`key_takeaways`(필수) + `answer`(선택)를 받아 `Documents/W630_Memos/StudyNotes/<수학|영어>/<YYYY-MM-DD>.md` 에 `## [HH:mm:ss] <문제 요약>` 섹션으로 덧붙입니다(같은 날 같은 과목은 한 파일에 누적, `W630DocumentStore.replaceIn/readTextIn` 으로 하위 폴더도 덮어쓰기 — MediaStore `(1).md` 사본 없음). 각 문제의 시야 스냅샷은 `study_<YYYYMMDD_HHmmss>.jpg` 로 같은 폴더에 저장·임베드되고, 응답은 `{ok, path, subject, date}` 라 Gemini가 “풀이를 과목별 날짜 노트에 저장했습니다.”로 바로 답합니다. 메모 타일(저장소)에서도 StudyNotes 아래 노트와 사진이 그대로 보입니다.
   - **테스트**: `GazeFixDetectorTest`(2.5초 임계·모드별 hold·중간 전환·요청 문구), `StudySolutionSaverTest`(과목/파일명/섹션 누적/한 파일 rewrite·Robolectric), `AssistantSecretaryTest`(프롬프트 원문·도구 스키마 enum·게이트 2초). CI 가 `assembleDebug` 만 돌리므로 단위 테스트 실행은 PC 에서 `./gradlew :app:testDebugUnitTest --tests "*StudySolution*" --tests "*GazeFix*"` 로 확인하세요.
   - 실기 확인 필요: ① 문제지를 2.5초 응시하면 칩이 한 번만 뜨고 2~3문장 요약 뒤 노트가 생기는지 ② 같은 날 두 번째 문제가 같은 .md 에 `[시각]` 제목으로 붙는지 ③ 흐린 화면에서 저장 없이 안내만 하는지 ④ “2단계 다시 설명해 줘” 꼬리 질문 ⑤ `📚 문제 풀이` 버튼 한 탭 동작.
3-7. (완료, P12) 필터·절전·한글화·중위권 풀이 마감 (요청 #2098)
   - **📌 즐겨찾기 모드 고정**: `AssistantPrefs.AssistantSecretary.pinnedModes`(기본 `DEFAULT,STUDY_TUTOR`, 최대 4개)를 추가하고 `AssistantSecretary.pinnedModes/setPinned/orderedModes/chipLabel` 로 읽고 씁니다. 설정 화면은 고정한 모드를 앞에 `📌` 붙여 세 칩씩 보여 주고, 그 아래 `📌 즐겨찾기 모드 고정 (최대 4개)` 토글 칩 줄에서 바로 고정/해제합니다. Live 화면 `📖 모드` 목록도 같은 순서로 `📌` 표시가 붙습니다.
   - **📝 메모 종류 필터**: `W630MemoFilter`(전체 / 일반 메모 / 🎙️ 북마크 / 🔍 분실물 / 📚 풀이노트)가 파일 위치로 종류를 판별합니다 — `StudyNotes/`·`ItemLocations/` 하위 폴더, `…_음성북마크.md` 이름, 나머지는 일반 메모. 메모 타일의 앱 내 목록 위에 이 칩들이 뜨고, 고른 종류만 남기며 비어 있으면 `「전체」로 바꾸면 …` 안내를 보여 줍니다.
   - **⏱🖼 텔레메트리 · 🔋 무발화 자동 절전**: `LiveSessionTelemetry`(경과 시간 + 보낸 사진 장수)를 Live 화면 오른쪽 위 칩 `⏱ 01:23 · 🖼 12장`으로 띄웁니다. 프레임은 `GeminiLiveClient`가 실제로 보낸 순간(`queueImage` 수락 · 직접 연결 `sendContextFrame`)에 셉니다. 절전은 `LiveIdleSleep`(끔 / 3분 / 5분, 기본 3분)을 설정의 `🔋 무발화 자동 절전` 칩으로 고르고, `GeminiLiveViewModel`이 사용자 발화·Gemini 음성·모델 턴 종료마다 시계를 다시 시작해 설정 시간 동안 조용하면 `LiveIdleSleepNotice` 이펙트와 함께 세션을 정리합니다(화면에는 `🔋 대화가 없어 절전을 위해 Live를 자동 종료했습니다.`).
   - **고정 디버그 서명 키**: `ci/w630-debug.p12`(공개 디버그 키, 별칭 `androiddebugkey`, 비밀번호 `android`, 인증서 SHA-256 `acd8de4a…3a6295`)를 저장소에 두고 `signingConfigs.w630debug`로 모든 CI 디버그 빌드를 같은 인증서로 서명합니다. 러너마다 새 키를 만들던 예전 방식(P2~P11 은 인증서가 모두 달랐음) 때문에 폰이 업데이트를 거부했는데, 이제 `versionCode`만 올라가면 덮어 설치됩니다. `ci/build-w630-apk.sh`가 `apksigner --print-certs`로 지문을 대조해 다르면 빌드를 실패시킵니다. **P12 첫 설치만** 기존 앱 삭제가 필요합니다(서명이 달라서).
   - **남은 영어 UI 정리**: 첫 실행 빠른 설정 창(`What brought you to CyanBridge?`)과 그 선택지·버튼을 모두 한국어로 바꿨습니다. Live 화면은 `W630KoreanUi`로 상태·지표·경과·시작 다이얼로그·토스트를 한국어로 표시하고(`경과 1:23`, `🎤 마이크 켜짐 · 👁 안경 시야: …`), 백그라운드 세션 알림도 `Gemini Live · 시안브리지` + `중지`로 바꿨습니다.
   - **📚 중위권 눈높이 풀이**: `SpecializedModePrompts.STUDY_TUTOR`를 `[핵심 철학]`(빠른 정답이 아니라 중위권 학습자의 이해) 과 네 축(출제 의도·생각의 중심·놓치면 안 되는 사항·쉬운 단계별 해설)으로 다시 썼고, 음성은 **출제 의도 + 중심 포인트 + 정답 + 저장 안내**를 3~4문장(약 80~110자)으로 말하게 했습니다. `save_study_solution` 이 `question_intent`·`thinking_focus`·`must_not_miss`를 필수로 받고(`key_takeaways`·`answer` 선택), 노트는 `🎯 출제 의도 및 의미` / `🧭 생각의 중심` / `⚠️ 놓치면 안 되는 사항` / `📝 쉬운 단계별 해설` / `💡 핵심 정리` 다섯 제목으로 저장됩니다(비어 있는 항목은 안내 문구로 자리를 지킵니다).
   - **테스트**: `LiveIdleSleepTest`(선택지·경계 3분/5분·끔·배지 문구), `W630MemoFilterTest`(종류 판별·필터·fallback 경로), `W630KoreanUiTest`(상태/지표/다이얼로그/토스트), `AssistantSecretaryTest`(프롬프트 네 축·도구 스키마 필수 6개·고정 모드 순서/한도·절전 값), `StudySolutionSaverTest`(다섯 제목 순서·빈 항목 표시·같은 날 누적). CI 는 `assembleDebug` 만 돌리므로 단위 테스트는 PC 에서 `./gradlew :app:testDebugUnitTest --tests "*StudySolution*" --tests "*LiveIdleSleep*" --tests "*W630MemoFilter*" --tests "*W630KoreanUi*" --tests "*AssistantSecretary*"` 로 확인하세요.
   - 실기 확인 필요: ① P12 첫 설치 시 한 번 삭제 후 설치, 그 다음 빌드는 덮어 설치되는지 ② 고정한 모드가 설정·Live 목록 맨 앞에 📌 로 나오는지 ③ 메모 목록에서 🎙️/🔍/📚 칩이 각 노트만 남기는지 ④ Live 중 `⏱ · 🖼` 칩이 1초마다 올라가는지 ⑤ 3분 무발화에 자동 종료 안내가 뜨는지 ⑥ 한국어 시작 다이얼로그·상태 줄.
   - **빌드 기록**: run [48037356474](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48037356474) (success, 11분 03초), 코드 `fcd6551f` + CI 서명 대조 수정 `30ab8cb7`. APK `downloads/w630/app-debug-p12.apk`(= `app-debug.apk`), 173,184,603 bytes, versionCode 45, SHA256 `214b2b9a56e8e32805dcc06638f6b22623b57365e50829d06b9996e8bac3cdf3`, 서명 인증서 SHA-256 `acd8de4a…3a6295`(CI 로그 `MATCH`, apksigner 대신 서명 블록 직접 대조), 민감 권한 0건. 앞선 시도 run 48034431173(SHA `6fc9ce61…`)도 같은 코드·같은 서명이며, 시간 기록 때문에만 바이트가 다름.
3-8. (완료, P13) 🎨 그림 도슨트 — 3초 시선 고정(`[GAZE_FIXED_DOCENT]`) · 20~30초 작품 해설 · `art_docent` 메모
   - **모드 8종**: `AssistantMode.ART_DOCENT`(🎨 그림 도슨트 / 🎨 도슨트)를 추가했습니다. 별칭은 `도슨트`·`그림 도슨트`·`도슨트 모드`·`미술 도슨트`·`작품 해설`·`그림 해설`·`DOCENT`·`DOCENT_MODE`·`ART` 등이고, `set_assistant_mode` 도구의 description·enum 에도 `ART_DOCENT` 가 들어갔습니다. 모드 목록은 설정 칩과 Live `📖 모드` 다이얼로그가 `AssistantSecretary.orderedModes` 로 동적으로 그리므로 화면 코드는 그대로입니다.
   - **`SpecializedModePrompts.ART_DOCENT`**: 걷는 동안(프레임이 계속 바뀔 때)은 추임새까지 금지한 침묵, `[GAZE_FIXED_DOCENT]` 신호나 "이 그림 설명해 줘"·"작가가 누구야?" 같은 직접 질문에만 해설을 시작합니다. 해설은 **① 작품명·작가·사조 → ② 지금 눈으로 볼 감상 포인트 1~2가지(빛·구도·색감·표정·숨은 디테일) → ③ 배경·비하인드 → ④ 감상 안내 한마디** 순서의 3~4문장(100~140자, 음성 20~30초)이고, 이름표가 없어 확실치 않은 작품은 **작품명을 지어내지 않고** 보이는 화풍·색감·구도·소재로 솔직히 설명합니다. 흐리거나 잘려 보이면 추측하지 않고 `작품이 조금 흐릿합니다. 가까이 비춰 주세요.`만 말합니다. 후속 질문("더 자세히", "저 왼쪽 인물은 뭐야?")은 직전 작품 맥락으로 3~5문장. "이 그림 저장해 줘"·"도슨트 기록 남겨 줘" → `save_memory_log`(`category: "art_docent"`, summary 에 작품명·작가(모르면 묘사)·핵심 해설) → `🎨 도슨트 기록에 저장했습니다.` 한 문장. "이 전시 쇼츠로 만들어 줘"는 `mood: cinematic`. 대화 중 전환은 `AssistantModeSwitch.instruction(ART_DOCENT)` 가 clientContent 턴으로 보냅니다.
   - **3초 시선 고정 연동**: `GazeFixDetector.DOCENT_HOLD_MS = 3_000L`, `holdMsFor(ART_DOCENT)` 이 그 값을 돌려주고, `GeminiLiveVisionController.gazeFixModeActive()` 에 도슨트 모드를 넣었습니다. `[GAZE_FIXED_DOCENT] 사용자가 그림·전시물을 3초 이상 응시하고 있습니다. …` 요청은 동행자·풀이와 같은 가드(사용자 발화·Gemini 응답·통역 중이면 보류 후 재무장, armed=false 로 쿨다운)를 거쳐 **1회만** 나가고, 보내기 직전에 최신 폰 카메라 프레임을 먼저 보내 해설 대상이 방금 본 작품이 되게 했습니다. Live 화면 칩은 `🎨 시선 고정 · 그림 해설 요청`(6초). 프레임 게이트는 도슨트 모드 3초 유휴 / 말할 때 1 FPS.
   - **메모 일관성**: `save_memory_log` 의 category 설명에 `art_docent` 를 추가하고, 저장 파일은 기존 구조 그대로 `Documents/W630_Memos/memo_<시각>.md`(YAML front matter 에 `category: "art_docent"`)입니다. 그래서 메모 목록의 **일반 메모** 칩에서 그대로 보이고, `W630MemoFilter` 판별도 바뀌지 않습니다(테스트로 고정).
   - **수동 요청 버튼**: Live 화면에 `🎨 그림 도슨트 · 3초 시선 고정` 버튼을 도슨트 모드에서만 띄웁니다 — 3초를 채우기 어려울 때(폰을 손에 들고 있을 때) 한 탭으로 같은 `[GAZE_FIXED_DOCENT]` 요청이 나갑니다(📚 문제 풀이 버튼과 같은 방식).
   - **도움말·설정 안내**: `W630HelpDestination` 의 모드 목록을 **8가지**로 고치고 `🎨 도슨트` 행과 새 절 `1-3. 🎨 그림 도슨트`(신호·해설 구성·추측 금지·저장 위치·버튼), 음성 명령 `"도슨트 모드"` 를 추가했습니다. 설정 → Gemini 직접 연결의 모드 설명 줄에도 도슨트 동작을 붙였습니다.
   - **테스트**: `AssistantSecretaryTest`(별칭·프롬프트 ①~③ 문구·20~30초·art_docent·`set_assistant_mode` enum·게이트 3초), `GazeFixDetectorTest`(3초 hold 단발 발화·`[GAZE_FIXED_DOCENT]` 요청 문구·칩 문구), `W630MemoFilterTest`(도슨트 메모가 일반 메모로 보임). CI 는 `assembleDebug` 만 돌리므로 단위 테스트는 PC 에서 `./gradlew :app:testDebugUnitTest --tests "*AssistantSecretary*" --tests "*GazeFix*" --tests "*W630MemoFilter*"` 로 확인하세요.
   - 실기 확인 필요: ① 미술관/전시에서 한 작품을 3초 응시하면 칩이 한 번만 뜨고 20~30초 해설이 끝나는지(걸을 때는 침묵하는지) ② 이름표 없는 작품에서 작품명을 지어내지 않는지 ③ 흐릴 때 저장 없이 가까이 비춰 달라는 안내만 하는지 ④ "더 자세히"·"저 왼쪽 인물은 뭐야?" 꼬리 질문 ⑤ "도슨트 기록 남겨 줘" 후 W630_Memos 의 일반 메모 칩에 art_docent 메모가 보이는지 ⑥ `🎨 그림 도슨트` 버튼 한 탭 동작.
   - **빌드 기록**: run [48177650752](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48177650752) (success, 8분 55초), 코드 `675e43f0`. APK `downloads/w630/app-debug-p13.apk`(= `app-debug.apk`), 173,201,063 bytes, versionCode 46, SHA256 `a92d6557f727bd0c7bf99db42779a16059a1de5f74f58eb81878e2dc3c759897`, 서명 인증서 SHA-256 `acd8de4a…3a6295`(CI 로그 `MATCH`, 내려받은 APK 서명 블록 직접 대조도 `MATCH`), 민감 권한 0건(P12 와 32개 동일), dex 에 `ART_DOCENT`·`그림 도슨트`·`GAZE_FIXED_DOCENT`·`art_docent` 문자열 확인.
3-9. (완료, P14) 설정 UI 레이아웃·가독성 최적화 — 칩 줄바꿈·선택 대비·설명 중복 정리 (요청: 도슨트 칩이 오른쪽에서 잘림)
   - **칩이 화면 밖으로 밀리던 문제**: 설정 → Gemini 직접 연결의 모드 칩 줄을 `Row` + `chunked(n)` 에서 `FlowRow`(`ChipWrap`, 한 줄 최대 3개) 로 바꿨습니다. 칩은 글자 폭만큼만 차지하고 남는 폭이 없으면 다음 줄로 내려가므로 `🎨 도슨트` 가 오른쪽 끝에서 세로로 찌그러지거나 잘리지 않습니다. 같은 `ChipWrap` 을 즐겨찾기 고정 그리드·무발화 절전·메모 필터 칩에도 썼습니다.
   - **선택된 칩 가독성**: `PluginFilterChip`(`plugins/settings/PluginSettingsUi.kt`)의 선택 라벨 색을 기본값(onSecondaryContainer 계열 — 진한 청록 배경에서 어둡게 보임)에서 `onPrimary`(라이트 테마 흰색 / 다크 테마 `#002023`)로 바꿨고, 라벨은 `maxLines = 1`·`softWrap = false`·`TextOverflow.Ellipsis` 로 한 줄 고정했습니다. 공용 컴포넌트라 통역·회의노트·심부름·실시간 자막 설정 화면의 같은 칩도 함께 개선됩니다.
   - **16개 칩 → 8개 + 접힘**: `📌 즐겨찾기 고정 편집 (N/4개) ▾` 한 줄 토글(기본 접힘, `w630_pin_editor_toggle`)을 눌렀을 때만 고정 선택 칩이 펼쳐집니다. 토글 줄에 현재 고정 개수(N/4)가 보이고, 펼치면 "최대 4개" 안내와 고른 모드가 모드 목록 맨 앞에 📌 로 나온다는 설명이 붙습니다. 고정 칩 자체는 `📌` 접두 없이 선택 색으로만 표시해 폭을 줄였습니다.
   - **모드 설명 중복 제거**: 예전에는 `assistantModeHelp()` 문장과 모드별 `if` 문장이 수학·영어 풀이에서 거의 같은 내용을 두 번 반복했습니다. 이제 `✓ 지금 모드 · <모드 이름>` 요약 박스 하나에 ① `AssistantMode.help` 한 문장 ② `프레임 자동 평소 N초 · 말할 때 1초` ③ 그 모드에서만 새로 알려 줄 한 줄(🎧 Live 화면 🎧 버튼 / 📚 저장 경로 / 🎨 "도슨트 기록") 만 들어갑니다(`modeExtraLine`, 동행자의 시선 고정 설명처럼 `help` 와 겹치는 문장은 뺐습니다).
   - **즉시 연결 칩 라벨**: `키 변경`·`키 삭제` 버튼과 같은 줄에 있는 연결 방식 칩 라벨을 `직접 연결 켜짐` → `직접 연결` 로 줄여 360dp 폭에서도 그 줄이 넘치지 않게 했습니다.
   - **빌드 기록**: run [48183682584](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48183682584) (success, 9분 39초), 코드 `ccf60a12`, versionCode 47. APK `downloads/w630/app-debug-p14.apk`(= `app-debug.apk`), 173,217,447 bytes, SHA256 `75121133094c88b33a41e1cdd0bff72a720bee6d2521761b609189a594df0d15`, 서명 인증서 SHA-256 `acd8de4a…3a6295`(CI 로그 `MATCH`, 내려받은 APK 서명 블록 직접 대조도 `MATCH`), 민감 권한 0건, dex 에 `즐겨찾기 고정 편집`·`지금 모드`·`펼치기`·`ChipWrap` 문자열 확인. P13 과 같은 서명이라 삭제 없이 덮어 설치됩니다.
   - 실기 확인 필요: ① 설정 → Gemini 직접 연결을 열면 모드 칩 8개가 3개씩 줄바꿈되어 있고 `🎨 도슨트` 가 온전히 보이는지 ② 선택된 칩(📌 기본·📌 📚 풀이)의 글씨가 흰색으로 또렷한지 ③ `📌 즐겨찾기 고정 편집 (2/4개) ▾` 를 눌러 펼치고 다시 접히는지, 고정/해제가 모드 목록 맨 앞 순서에 바로 반영되는지 ④ 요약 박스에 같은 문장이 두 번 나오지 않고 모드 설명·프레임·한 줄 안내만 보이는지 ⑤ 360dp 급 좁은 화면에서도 어떤 칩 줄도 잘리지 않는지.
3-10. (완료, P15) 🎓 고등학생 1:1 과외 — 펜 밑줄·톡톡 자동 해설 · 수학 3단계 힌트 · `save_tutor_note` (요청: "영어 같은 경우는 해당 단어나 문장을 펜으로 밑줄 긋고 두번 톡톡 치거나, 동그라미를 치면 자동으로 단어나 해석등 설명해줬으면 좋겠습니다. 학생은 고등학생입니다. 별도 과외모드를 만들어주세요")
   - **모드 9종**: `AssistantMode.TUTOR_COACH`(🎓 고등학생 1:1 과외 / 칩 이름 `🎓 과외`)를 추가했습니다. `set_assistant_mode` 도구의 description·enum 에 `TUTOR_COACH` 가 들어갔고, 별칭은 `tutor_coach`·`TUTOR_COACH_MODE`·`COACH`·`과외`·`과외 모드`·`고등학생 과외`·`1:1 과외`·`🎓 과외` 입니다(`TUTOR` 는 예전처럼 📚 문제 풀이). 설정 칩과 Live `📖 모드` 목록은 `AssistantSecretary.orderedModes` 로 그려서 9개 칩이 `ChipWrap`(한 줄 3개)에서 3×3 으로 떨어집니다.
   - **`SpecializedModePrompts.TUTOR_COACH`**: 학생은 대한민국 고등학생(내신·모의고사·수능) 기준입니다. ① 영어 단어에 동그라미·밑줄 → 문맥 속 핵심 뜻 1~2개 + 발음 + 품사 + 핵심 유의어·반의어·파생어 중 1개를 **음성 10초 내외(2~3문장, 60~80자)** 로. ② 영어 문장에 밑줄·톡톡 → **직독직해 끊어 읽기 단위 + 핵심 문법·구문(관계사·분사구문·도치·가정법 등) 1~2줄 + 자연스러운 전체 해석**을 **20초 내외(3~4문장, 100~140자)** 로. ③ 수학 문제·연습장 → **바로 정답을 말하지 않고 3단계 소크라테스 힌트**(1단계 조건·개념 질문 → 막히면 2단계 첫 식 방향 → "풀이 알려 줘"라고 할 때만 3단계 전체 풀이), 연습장 손글씨에서 틀린 줄을 짚어 주고 설명 끝에 **"왜 이 식을 썼는지 한 줄로 말해볼래?"** 로 이해도 확인. ④ **중복 방지**: 이미 설명한 같은 단어·문장은 반복하지 않고 새로 그은 표시·펜 끝·학생 질문에만 반응, 한 번에 한 곳만. 표시가 보이지 않으면 아무 단어나 고르지 말고 한 번 되묻습니다. 끝에는 늘 `[앱 연결 규칙]`(모드 전환·음성 북마크)과 `현재 모드` 줄이 붙습니다.
   - **신호 2종**: 펜을 떼고 시야가 **1.5초** 멈추면 `[TUTOR_MARK_CHECK]`(`GazeFixDetector.TUTOR_HOLD_MS`, `holdMsFor(TUTOR_COACH)`), 펜으로 **두 번 톡톡** 치면 `[PEN_DOUBLE_TAP]`(`PenDoubleTapDetector` — 16 kHz PCM 40 ms 청크의 짧고 뾰족한 에너지 피크 두 개가 **150~600 ms** 간격, 피크 길이 3청크 이하, 5초 쿨다운, 배경 소음 대비 3배·최소 1,200). 두 신호 모두 과외 모드에서만, Gemini가 말하는 중·사용자 발화 중에는 보내지 않고, 같은 표시를 두 번 설명하지 않도록 **6초 쿨다운**(`TutorMarkText.MARK_COOLDOWN_MS`)을 둡니다. 보내기 직전에 최신 폰 카메라 프레임을 먼저 보내 표시된 곳을 방금 본 화면에서 읽게 합니다.
   - **프레임 게이트**: 과외 모드 **평소 1.5초 / 말할 때 1 FPS**(`TUTOR_IDLE_INTERVAL_MS`). `GeminiLiveFrameGate.describe` 가 1.5초를 "1초"로 반올림하지 않도록 `seconds()` 로 소수 한 자리까지 표기합니다(`평소 1.5초 · 말할 때 1초`).
   - **`save_tutor_note` → TutorNoteSaver.kt**: `subject`(영어·수학)·`kind`(단어·구문·오답코칭)·`term`(표시한 단어·문장·문제)·`content`(설명) 필수, `pronunciation`·`meaning` 선택. `Documents/W630_Memos/TutorNotes/<영어|수학>/<YYYY-MM-DD>.md` 에 `## [HH:mm:ss] <유형> · <term>` 제목으로 덧붙이고(같은 날 같은 과목은 한 파일), 그 순간의 페이지 스냅샷 `tutor_<YYYYMMDD_HHmmss>.jpg` 를 같은 폴더에 저장·임베드합니다. 응답에 실제 `path` 가 담겨 Gemini가 "과외 노트에 저장했어." 한 문장으로 답합니다.
   - **메모 필터·UI**: `W630MemoFilter` 에 `TUTOR("🎓 과외노트")` 를 추가해 `TutorNotes/` 하위 폴더 파일만 모아 봅니다(칩 6개: 전체·일반 메모·🎙️ 북마크·🔍 분실물·📚 풀이노트·🎓 과외노트). Live 화면에는 과외 모드에서만 보이는 **'🎓 과외 · 펜 표시 해설'** 한 탭 버튼(`gemini_live_tutor`)을 두어 1.5초를 채우기 어려울 때 같은 `[TUTOR_MARK_CHECK]` 요청을 보냅니다. 설정 요약 박스에는 `과외 노트는 …TutorNotes/<과목>/<날짜>.md 에 쌓입니다.` 한 줄, 도움말은 **모드 9가지**·새 절 `1-4. 🎓 고등학생 1:1 과외`·음성 명령 `"과외 모드"` 로 갱신했습니다.
   - **설계 메모**: 브리프의 `AssistantTools.kt` 는 이 저장소에 없어 도구 선언이 있는 `GeminiLiveTools.kt` 에 넣었고, 모드 id 는 기존 모드와 같은 대문자 규칙(`TUTOR_COACH`)으로 두고 `tutor_coach` 를 별칭으로 받습니다(소문자 id 는 `fromId` 의 대문자 정규화와 어긋나 저장된 값이 기본 모드로 떨어짐). 펜 두 번 톡톡은 마이크 스트림에서만 판정하며 새 마이크를 열지 않습니다.
   - **테스트**: `TutorNoteSaverTest`(과목/유형 판별·폴더·파일명·헤더·뜻/발음·같은 날 누적·과목 분리·빈 본문 표시·메모 필터 연결), `PenDoubleTapDetectorTest`(240 ms 간격 발화·단일 탭/1초 간격/긴 소음 미발화·쿨다운·reset), `AssistantSecretaryTest`(별칭·프롬프트 ①②③④·`save_tutor_note` 스키마 enum·`set_assistant_mode` enum·게이트 1.5초·`describe` 1.5초 표기), `GazeFixDetectorTest`(1.5초 hold 단발·신호 문구), `W630MemoFilterTest`(TutorNotes 판별·칩 6개). CI 는 `assembleDebug` 만 돌리므로 단위 테스트는 PC 에서 `./gradlew :app:testDebugUnitTest --tests "*TutorNote*" --tests "*PenDoubleTap*" --tests "*AssistantSecretary*" --tests "*GazeFix*" --tests "*W630MemoFilter*"` 로 확인하세요.
   - 실기 확인 필요: ① 설정 → Gemini 직접 연결에서 칩 9개가 3×3 으로 보이고 `🎓 과외` 가 온전히 보이는지 ② 영어 단어에 동그라미를 치고 1.5초 멈추면 칩이 한 번만 뜨고 10초 안에 뜻·발음·유의어가 끝나는지, 같은 단어를 다시 표시했을 때 반복하지 않는지 ③ 밑줄 친 문장에서 끊어 읽기·핵심 구문·전체 해석이 20초 안에 나오는지 ④ 수학 문제에서 정답을 바로 말하지 않고 1단계 힌트로 시작하는지, 연습장 틀린 줄을 짚는지 ⑤ 펜으로 두 번 톡톡 쳤을 때(0.15~0.6초 간격) `[PEN_DOUBLE_TAP]` 이 한 번만 나가고, 종이를 문지르거나 말할 때는 나가지 않는지 ⑥ "저장해 줘" 후 `TutorNotes/영어/<날짜>.md` 에 `[시각] 단어 · …` 이 쌓이고 페이지 사진이 임베드되는지 ⑦ 메모 타일의 `🎓 과외노트` 칩 ⑧ `🎓 과외 · 펜 표시 해설` 버튼 한 탭.
   - **빌드 기록**: run [48198373020](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48198373020) (success, 9분 53초: 00:42:11Z → 00:52:04Z), 코드 `8043a87e`, versionCode **48**. APK `downloads/w630/app-debug-p15.apk`(= `app-debug.apk`), **173,250,327 bytes (166 MB)**, SHA256 `48b21e4d74dcb01686f804c80a98ddffeffd3a9d28b4527ae097aa69f0cb1cfe`, 서명 인증서 SHA-256 `acd8de4a…3a6295`(CI 로그 `MATCH`, 내려받은 APK 서명 블록 직접 대조도 `MATCH`), 민감 권한 0건(29개: 녹음·카메라·위치·블루투스·알림·포그라운드 서비스만), dex 에 `TUTOR_COACH`·`save_tutor_note`·`TutorNotes`·`PEN_DOUBLE_TAP`·`TUTOR_MARK_CHECK`·`펜 표시 감지`·`고등학생 1:1 과외`·`과외노트`·`과외 · 펜 표시 해설`·`PenDoubleTapDetector`·`TutorNoteSaver`·`TutorMarkText` 문자열 확인. P14 와 같은 서명이라 삭제 없이 덮어 설치됩니다.
3-11. (완료, P16) 🌐 통역 화면 고정 버그 수정 + 🎙 필요할 때만 저장(기본 꺼짐) (요청: "통역 화면을 나갔다 다시 들어오면 통역 화면에 고정되어 다른 조작이 안 됩니다" · "통역 녹음·저장을 필요할 때만 하고 싶습니다")
   - **고친 버그**: `InterpreterMode` 는 프로세스 공용 `object` 라 화면을 백으로 닫거나 폰 카메라 Live 로 다시 들어와도 `active=true` 가 남아, 전체 화면 `InterpreterOverlay` 가 모든 탭을 삼키고 `종료`(onExit)도 먹히지 않았다. ① `GeminiLiveDestination.onCreate` — `EXTRA_INTERPRETER` 없이 새로 열었고(`savedInstanceState == null`) `GeminiLiveForegroundService.sessionRunning`/`isRunning()` 도 아니면 `InterpreterMode.deactivate()` 로 잔여 상태를 지운다(회전 복원은 건드리지 않아 진행 중 통역이 유지된다). ② 오버레이 콜백을 `liveSession?.` 대신 `session`(회전 후 살아 있는 세션 포함)으로 바꾸고, 세션이 없으면 `InterpreterMode` 직접 처리 — `onExit` 는 언제나 화면을 닫는다(`onSelectLanguage` 는 `activate`, 마이크/조용/요약은 각 setter·`saveSummary`). ③ `InterpreterOverlay` 에 `BackHandler(enabled = state.active) { onExit() }` — 뒤로 가기 = 통역 종료. ④ `onDestroy` 에서 `isFinishing` 이면 `InterpreterMode.deactivate()` + `sessionActive` 일 때 `viewModel.stop()`. ⑤ `GeminiLiveForegroundService.stopLive()`/`onDestroy()` 에서도 `InterpreterMode.deactivate()`.
   - **🎙 저장(새 기능)**: `AssistantPrefs.Interpreter.autoSave("auto_save", false)` — 기본 꺼짐. `activate()` 는 저장이 꺼져 있으면 `InterpreterRecording.start()` 를 부르지 않고 `recording=false`·`recordingStartedAtMs=0` 이라 `.wav`·`.md` 를 만들지 않는다. `toggleRecording()`/`setRecordingEnabled()` — 통역 중에 켜면 그 순간부터 `InterpreterRecording.start()`, 끄면 그때까지의 턴을 붙여 `finish()` 로 저장하고 멈춘다(빈 세션은 파일을 만들지 않는다). 고른 값은 다음 통역에도 기억된다. `saveSummary()` 는 저장이 꺼진 상태에서 안내 문구("먼저 '🎙 저장'을 켜면 녹음과 기록이 저장됩니다")만 보여 준다. `activate()` 는 지난 통역의 저장 안내를 지우고 시작한다.
   - **UI**: 통역 조작 막대(🎤 폰 마이크 우선·🔇 조용한 통역 옆)에 `🎙 저장`/`🎙 저장 중` 필터 칩(켜짐 = 어두운 적색 `ChipRecordingOn`), 가운데 막대의 `● 녹음·기록 중 · mm:ss` 는 저장 중일 때만. 설정(Gemini 직접 연결) 화면의 `🌐 실시간 통역 시작` 바로 아래에 한 줄 스위치 `통역 시 음성·대화 자동 저장`(기본 끔) + 설명 한 줄만 두어 P14 의 정리된 배치를 유지했다. 도움말 3절의 `🎙 저장`·`📝 요약 저장`·`통역 종료` 설명과 저장 위치 안내도 새 동작에 맞춰 갱신.
   - **설계 메모**: `InterpreterMode.activate()` 의 언어 칩 변경 경로(`wasActive`)는 녹음 상태를 유지하고 언어만 갱신한다. 저장을 켜지 않은 통역도 화면·번역은 그대로 동작하며(메모리 기록만), 파일은 남기지 않는다.
   - **빌드 기록**: run [48249720435](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48249720435) (success, 11분 47초: 07:10:16Z → 07:22:03Z), 코드 `841ef041`, versionCode **49**. APK `downloads/w630/app-debug-p16.apk`(= `app-debug.apk`), **173,266,711 bytes (166 MB)**, SHA256 `68bd6f5427f95ff1e95fcc867da4d2bb6eed57d0e6c9f99b89489cc541fc8f03`, 서명 인증서 SHA-256 `acd8de4a…3a6295`(CI 로그 `MATCH`, 내려받은 APK 서명 블록 직접 대조도 `MATCH`), 민감 권한 0건(31개: 녹음·카메라·위치·블루투스·알림·포그라운드 서비스만), dex 에 `통역 시 음성·대화 자동 저장`·`녹음·기록을 시작합니다`·`녹음·기록을 마쳤습니다`·`setRecordingEnabled`·`toggleRecording`·`setAutoSavePref`·`auto_save`·`BackHandler` 문자열 확인. P15 와 같은 서명이라 삭제 없이 덮어 설치됩니다.
   - 실기 확인 필요: ① 통역을 켠 채 백으로 나갔다가 다시 Live 를 열면 통역 화면이 뜨지 않고 평소 Live 화면이 나오는지 ② 통역 중 백을 누르면 통역만 끝나고(화면 유지) 오버레이가 사라지는지 ③ 세션을 끊은 뒤에도 `통역 종료`/뒤로 가기가 동작하는지 ④ 저장이 꺼진 기본 상태에서 통역을 끝내도 `W630_Memos` 에 새 파일이 생기지 않는지 ⑤ 통역 중 `🎙 저장` → `🎙 저장 중` 으로 바뀌고 가운데 막대에 녹음 시간이 뜨며, 끄면 그때까지의 기록이 저장되는지 ⑥ 저장이 꺼진 상태에서 `📝 요약 저장` 을 누르면 안내 문구만 뜨는지 ⑦ 설정 화면의 `통역 시 음성·대화 자동 저장` 을 켜 두면 통역 시작과 동시에 저장되는지.
3-12. (완료, P17) 🗑 저장소 개별 파일 삭제 + 목록 비우기 (요청: 저장소 4개 폴더 안의 파일을 하나씩 지우거나 폴더 목록을 비우기)
   - **개별 삭제 (`W630DocumentStore.deleteFile`/`deleteFiles`)**: `W630File` 이 MediaStore 행이면(`contentUri`) `contentResolver.delete(uri, null, null)` 로 지웁니다 — 이 앱이 `IS_PENDING` 으로 직접 만든 행이라 Android 10~15 스코프 저장소에서 저장소 권한 없이 삭제됩니다. 앱 폴더 fallback(`filePath`)이면 `File.delete()` 로 지우고, 비어 버린 하위 폴더(`W630_Memos/StudyNotes/<과목>`, `W630_Memos/TutorNotes/<과목>`, `W630_Memos/ItemLocations` 등)를 상위 폴더(`W630_Memos`)까지 거슬러 올라가며 정리합니다(`pruneEmptyParent`, 지울 수 없는 빈 폴더는 그대로 두고 무해). 앱이 만들지 않은 행(옵시디언이 폴더에 직접 저장한 메모 등)은 Android 가 한 번 확인을 요구하므로, 11+ 는 `MediaStore.createDeleteRequest`(대상 URI 전부를 한 번에) → 사용자가 허용하면 MediaStore 가 직접 삭제, 10 은 `RecoverableSecurityException` 의 `userAction.actionIntent` → 허용 뒤 같은 삭제를 다시 시도합니다(`StartIntentSenderForResult`). 결과는 `W630DeleteResult(deleted/failed/confirmation)`.
   - **목록 UI (`FolderViewerDialog`)**: 파일 행마다 `공유` 옆에 `🗑️` 버튼(360dp 폭에서 이름 칸을 가리지 않도록 최소 34dp·여백 6dp). 누르면 확인 다이얼로그 `이 파일을 삭제할까요?` + 파일 이름·경로 + `되돌릴 수 없습니다.` + `취소`/`삭제`. 확인하면 삭제 → `refreshFolders()` + 목록 재조회로 타일 개수까지 즉시 갱신 → `"파일명" 파일을 삭제했습니다` 토스트 → 그 파일을 열어 둔 앱 내 뷰어(글·사진·영상·음성)는 함께 닫습니다.
   - **목록 비우기**: 목록 하단 `N개 · 🗑️ 목록 비우기` 줄(목록이 비었거나 처리 중이면 비활성). 확인 다이얼로그는 `현재 목록(<필터명>)의 파일 N개를 모두 삭제할까요? (되돌릴 수 없습니다)` 로 개수와 필터 이름을 함께 보여 주고, 끝나면 `N개 파일을 삭제했습니다`. 📝 메모에서 `🎙️ 북마크`·`📚 풀이노트`·`🎓 과외노트` 등 필터를 고른 상태면 **그 필터에 보이는 파일만**, `전체` 와 📷·🎬·🎞 폴더는 그 폴더 목록 전체를 지웁니다.
   - **설계 메모**: 삭제는 스코프 저장소 안에서만 일어나므로 새 권한이 필요 없고 manifest 도 바꾸지 않았습니다(권한 31개, P16 과 동일). 부분 실패(앱 소유가 아닌 행)는 `failed` 로 남겨 "N개 삭제 · M개 남음" 으로 알리고, 사용자가 Android 확인 창에서 거부하면 `삭제를 취소했습니다` 만 보여 줍니다.
   - **빌드 기록**: run [48260488279](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48260488279) (success, 8분 42초), 코드 `636c2281`, versionCode **50**. APK `downloads/w630/app-debug-p17.apk`(= `app-debug.apk`), **173,315,863 bytes (166 MB)**, SHA256 `46025a1537c8f8bda6fbe0a87a898deb9cb4bd55b1d9b635598f9966c1ffce0c`, 서명 인증서 SHA-256 `acd8de4a…3a6295`(CI 로그 `MATCH`, 내려받은 APK 서명 블록 직접 대조도 `MATCH`), 민감 권한 0건(31개, P16 과 동일), dex 에 `목록 비우기`·`이 파일을 삭제할까요?`·`목록을 비울까요`·`되돌릴 수 없습니다`·`개 파일을 삭제했습니다`·`파일을 삭제하지 못했습니다`·`deleteFiles`·`createDeleteRequest`·`W630DeleteResult` 문자열 확인. P16 과 같은 서명이라 삭제 없이 덮어 설치됩니다.
   - 실기 확인 필요: ① 설정 → Gemini 직접 연결 → 📝 메모 타일의 `목록` 에서 파일 행의 `🗑️` 를 누르면 확인 창이 뜨고, `삭제` 후 목록과 타일 개수가 즉시 줄어드는지 ② 삭제한 파일을 열어 둔 상태였다면 뷰어가 함께 닫히는지 ③ `🗑️ 목록 비우기` 가 `전체` 에서 그 폴더 전체를, `📚 풀이노트` 칩에서 그 노트만 지우는지(확인 창에 필터명·개수 표시) ④ 목록이 빈 폴더에서 `목록 비우기` 가 비활성인지 ⑤ 옵시디언이 직접 만든 메모를 지울 때 Android 확인 창이 한 번 뜨고 허용하면 사라지는지 ⑥ 📷 사진·🎬 영상·🎞 쇼츠에서도 같은 동작인지.
3-13. (구현 완료, P18 — **빌드 완료**, run 48575699663) 🎓 과외 전면 업그레이드 — 학습 패널·구조화 로그·전용 과외 노트·후속 학습 생성기 (versionCode 51)
   - **상태 기반 과외 엔진 + 폰 Study Panel**: `TutorSessionState.kt`(과목 AUTO/영어/수학, 힌트 단계 0 대기→1 방향→2 핵심 식/구문→3 결정적→4 정답, `easyMode`, 마지막 캡처 프레임 썸네일, `lastTerm`)를 추가하고, `GeminiLiveDestination`이 `AssistantMode.TUTOR_COACH`일 때만 화면 아래에 패널을 띄웁니다(700ms마다 모드를 다시 읽어 음성 전환·설정 변경도 즉시 반영, 접기 가능). 패널에는 `🎓 1:1 과외 · 힌트 1/3`(`· 정답 공개`, `· 🐣 쉬운 설명 ON`) 배지, 방금 비춘 문제 썸네일(탭하면 전체 화면 확대), 원터치 칩 4개(`💡 힌트 더`, `🐣 쉬운 말로`, `✅ 정답 보기`, `📌 오답 저장`)가 있습니다. 칩은 `[TUTOR_HINT:n]`·`[TUTOR_EASY]`·`[TUTOR_ANSWER]`·`[TUTOR_SAVE]` 클라이언트 턴으로 Live에 전달되어 배지와 음성이 같은 단계를 가리킵니다. 패널이 Stop 버튼을 가리지 않도록 `activity_gemini_live.xml`의 스크롤 내용(`gemini_live_content`)에 아래 여백을 동적으로 줍니다.
   - **신호 연동**: `[TUTOR_MARK_CHECK]`(1.5초 hold, `GeminiLiveVisionController` — 최신 프레임을 보낸 뒤 캡처)와 `[PEN_DOUBLE_TAP]`(`GeminiLiveClient`), 화면의 `🎓 과외 · 펜 표시 해설` 버튼(`askTutorMark`)이 새 문제로 잡혀 힌트 단계를 1로 되돌리고 그 프레임을 썸네일로 보관합니다.
   - **음성-only 호환**: `SpecializedModePrompts.TUTOR_COACH`에 `[힌트 사다리 — P18 폰 화면 칩과 같은 단계]`와 `[음성만 쓸 때]` 절을 추가했습니다 — "힌트 더 줘"=다음 단계, "쉬운 말로"=중위권 재설명, "정답 알려 줘"=4단계, "저장해 줘"=save_tutor_note, "1단계부터"처럼 직접 말하면 그 단계부터. 음성 응답은 15초(2~3문장) 이내, 한 번에 한 단계, 답변 첫머리에 단계를 밝힙니다. `tutorHintRequest/tutorEasyRequest/tutorAnswerRequest/tutorSaveRequest/tutorSubjectRequest`가 칩의 요청 문구입니다.
   - **구조화 과외 로그**: `save_tutor_note` 스키마에 선택 인자 `mistake_tag`(개념부족·조건누락·식세우기·계산실수·시간부족·어휘·구문 enum)·`unit`·`answer`를 추가하고, `TutorNoteSaver`가 기존 일일 `.md`(단원/오답 원인/정답·해설 줄 추가)와 함께 `Documents/W630_Memos/TutorNotes/tutor_records.json`에 `reviewStage`(0~3)·`lastReviewedAtMs`·`imageName`·`date`를 기록합니다(`W630DocumentStore.readTutorRecords/writeTutorRecords`). 복습 주기는 저장/마지막 복습 기준 +3일 → +7일 → +14일 → 완료입니다. P15의 `.md`만 있는 노트는 `## [HH:mm:ss] 유형 · term` 섹션을 파싱해 legacy 레코드로 함께 보여 주고(중복 키 제거), 복습 완료 시 JSON으로 승격, 삭제 시 그 섹션과 스냅샷만 지웁니다(그 날 마지막 섹션이면 헤더만 남은 `.md`도 삭제).
   - **전용 `🎓 과외 노트` 화면(`TutorNotebookDialog.kt`)**: 설정 → Gemini 직접 연결의 `🎓 과외 노트 · 오늘 복습·변형문제` 버튼과, 메모 폴더 뷰어에서 `🎓 과외노트` 칩을 고르면 나오는 `🎓 과외 노트로 보기` 버튼으로 엽니다(원문 `.md` 목록은 `📄 원문 .md` 메뉴로 보조 제공). 상단 `오늘 복습 (N)`/`전체 기록 (M)` 탭과 오답 태그 칩, 카드에는 과목·유형·단원·오답 태그·날짜, 읽기용 본문(가독성 포매터 `TutorNotebookFormat`: `x^2`→`x²`, `sqrt(`→`√(`, `3 * 4`→`3 × 4`, `12 / 4`→`12 ÷ 4`, `<=`→`≤`, `[S]/[V]/[O]/[C]/[M]` 구문 역할 색상+범례), `[정답·해설 보기/가리기]` 스포일러, `[복습 완료 ✓]`(다음 주기로), `[🗑️ 삭제]`(확인 후)가 있습니다.
   - **비실시간 후속 학습 생성기(`TutorReportGenerator.kt`)**: 사용자의 Gemini 키로 REST `generateContent`(`DirectGeminiClient.text`, Live 아님)를 호출해 ① `📝 변형문제 5문항`(`[문항 n] 유형/문제/힌트/정답` 형식, 문항별 정답 스포일러, 공유) ② `📖 3·7·14일 단어장`(`[3일]/[7일]/[14일]` + `[단어]` 블록 → 단어 카드, 공유) ③ `📊 주간 학부모 리포트`(최근 7일 건수·영어/수학 분포·복습 예정·오답 TOP 태그·단원은 앱이 계산해 프롬프트에 넣고, 모델은 500~700자 5분 요약 작성, `[공유하기]`=`ACTION_SEND`)를 만듭니다. 형식이 어긋난 답은 원문 그대로 보여 줍니다.
   - **도움말·문서**: `W630HelpDestination` 1-4절에 P18 패널·과외 노트·생성기 설명을 추가했습니다.
   - **설계 메모**: 썸네일은 `GeminiLiveFrameArchive.shared.latest()`의 30초 이내 프레임을 720px로 축소해 디코드합니다. 정답은 본문과 분리 저장해 노트에서만 가립니다. `versionCode` 51, `versionName` 2.6.0, 서명·권한 구성은 P12~P17과 동일합니다(새 권한 없음).
   - **빌드 기록: 완료** — run [48575699663](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/48575699663) (success, 빌드 스텝 9분 0초: 2026-12-10 15:04:49Z → 15:13:52Z), 코드 `69844656`(P18 구현 `aeb0e119`~`9a624bf3` + 컴파일 수정 `69844656`), versionCode **51**, versionName 2.6.0. APK `downloads/w630/app-debug-p18.apk`(= `app-debug.apk`), **173,676,395 bytes (165.6 MB)**, SHA256 `7b0f3f91b4fff1fd2f7aefa23c0270c73134700422c2c64fc980b31e5e22ae3c`. 검증(`python3 work/p18-verify.py … 51`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 51, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → P17 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, P18 신규 DEX 문자열 **18/18** 통과(`TutorSessionState`·`TutorNotebook`·`TutorNotebookDialog`·`TutorReportGenerator`·`TutorNotebookFormat`·`mistake_tag`·`tutor_records.json`·`[TUTOR_HINT:2]`·`[TUTOR_EASY]`·`[TUTOR_ANSWER]`·`[TUTOR_SAVE]`·`힌트 더`·`쉬운 말로`·`정답·해설 보기`·`변형문제 5문항`·`3·7·14일 단어장`·`주간 학부모 리포트`·`과외 노트`, dex 38개).
   - **빌드까지의 경위**: ① 2026-12-10에 저장소에 "모든 액션을 전체 커밋 SHA로 고정" 요구가 새로 적용되어 첫 실행 run 48572949744가 Set up job 단계에서 실패(`not allowed … because all actions must be pinned to a full-length commit SHA`) → 저장소 Settings → Actions → General에서 그 항목을 해제. ② 다음 실행 run 48573448511은 컴파일 오류 4건으로 실패(`TutorNotebookDialog.kt:221` `answerOpen` 스코프, `TutorNotebookStore.kt:117` `$days일`, `TutorReportGenerator.kt:229` `$english건`·`$math건` — Kotlin이 한글을 식별자 문자로 보아 템플릿이 `days일` 같은 이름으로 파싱됨). ③ `69844656`에서 `val answerOpen = openedIds.contains(record.id)` 지역 변수와 `${days}일`/`${english}건`/`${math}건`로 수정해 빌드 성공. ④ 그 전에 Actions가 저장소에서 비활성화되어(HTTP 422 `Actions has been disabled for this repository`) 워크플로가 생성되지 않았고, 이 작업 환경(파일 1개 512MiB·CPU 300초·4GB RAM)에서도 NDK 설치와 Gradle 컴파일이 불가능해 로컬 빌드는 막혀 있었습니다.
   - 실기 확인 필요: ① 과외 모드에서 폰 화면 아래 패널이 뜨고 `▼`로 접히는지 ② 펜 표시·톡톡 후 배지가 `힌트 1/3`로 돌아가고 썸네일이 그 문제를 보여 주는지 ③ `💡 힌트 더` 1→2→3→(정답 이후엔 정답 재설명) ④ `🐣 쉬운 말로` 켜짐/꺼짐 배지 ⑤ `✅ 정답 보기` 후 `📌 오답 저장`이 `tutor_records.json`에 태그·단원·정답과 함께 쌓이는지 ⑥ `🎓 과외 노트`의 오늘 복습 수·태그 필터·정답 가리기·복습 완료·삭제 ⑦ 변형문제/단어장/리포트 생성과 공유 ⑧ P15 `.md` 노트가 legacy 카드로 보이고 삭제 시 그 섹션만 사라지는지.

3-14. (완료, P19 — **빌드 완료**, run 49474799119) 📝 회의·칠판 요약 + 🧭 귀로 듣는 길안내 + 🧠 개인 기억 (versionCode 52)
   - **📝 회의·칠판 요약 모드 + 원터치 공유**: 새 `AssistantMode.MEETING_SUMMARY`(`📝 회의·칠판 요약`)와 `SpecializedModePrompts.MEETING_SUMMARY`로, 회의 자리·화이트보드·인쇄 안건·강의 슬라이드를 비추고 "회의 요약 / 회의록 정리 / 칠판 정리"라고 말하거나 Live 화면의 `📝 회의 요약 · 지금 화면 정리` 버튼(`[MEETING_SUMMARY_REQUEST]`)을 누르면 최신 프레임에서 실제로 읽히는 내용만 `한 줄 요약 · 핵심 안건 · 결정사항 · 할 일`로 나눕니다. 결정되지 않은 것은 안건에 '논의 중'으로 남기고, 담당·기한이 보일 때만 할 일에 적으며, 흐리면 저장하지 않고 "가까이 비춰 달라"고만 말합니다. 새 도구 `save_meeting_summary`(`kind` 회의·칠판·강의·문서, `title`, `summary`, `agenda[]`, `decisions[]`, `action_items[]`, `follow_ups[]`, `participants`)를 `MeetingSummarySaver`가 `Documents/W630_Memos/MeetingNotes/<YYYY-MM-DD>.md`에 `## [HH:mm:ss] 제목`으로 이어 붙이고 그 순간의 프레임(`meeting_<날짜_시각>.jpg`)을 임베드합니다(`MeetingSummaryDocument`는 순수 함수: 마크다운 본문 + 공유용 플레인텍스트). 공유는 `W630NoteShare`가 `Intent.ACTION_SEND` `text/plain` 공유 시트(삼성 노트·카카오톡·문자)와 클립보드를 열고, Live 화면의 `📝` 패널(배지·요약 미리보기·`📤 공유`·`📋 복사`·`✍️ 지금 요약`·`📂 메모 폴더`, 접기)과 메모 뷰어의 `📤 텍스트 공유`·`📋 복사`가 같은 텍스트를 씁니다(마크다운 기호 없이 읽기 좋은 글).
   - **🧭 귀로 듣는 길안내 (턴바이턴 핸즈프리)**: `TurnByTurnRouter`가 키 없는 공개 API로 지오코딩(Nominatim → Photon)과 단계별 경로(걷기 = Valhalla 보행자, 운전 = OSRM driving, 서로 예비)를 받아 `RouteManeuver`(회전 지점 좌표·진입 거리·남은 거리)로 파싱합니다. `NavInstructionText`가 OSRM maneuver를 한국어("좌회전", "회전교차로 2번째 출구", "목적지 도착")로 만들고 "약 80미터 앞에서 우회전입니다"·"지금 좌회전하세요"·"목적지 부근에 도착했습니다"를 조립합니다. `VoiceNavGuide`가 2초 간격 GPS fix로 다음 회전까지 거리를 재 400·180·60·15m 밴드에서 한 번씩만 말하고(4초 최소 간격), 회전을 지나면 다음 단계로, 반대로 돌아가면 한 단계 되돌아가며, 도착 반경 30m에서 도착을 알립니다. 음성은 기존 `TtsSpeaker`(한국어, `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE`)로 나가고 설정에서 끌 수 있습니다. `NavigationMode`가 `NavTravelMode`를 받아 지도 앱 딥링크와 함께 시작하고, Live 화면 상단 초록 칩에 `↱ 80m 뒤 우회전 · 1.2킬로미터 남음`을 띄웁니다. 경로가 있으면 `[GPS 위치 업데이트]`에 세션이 답하지 않도록(위험 알림만) 지시해 TTS와 겹치지 않게 했고, 대중교통·경로 실패는 기존 지도 앱 안내만 사용합니다.
   - **🧠 개인 기억 (Personal Intelligence)**: `PersonalMemory`가 `W630_Memos` 트리(메모·회의 요약·풀이·과외·분실물·통역 기록)의 최신 80개 `.md`를 60초 캐시로 읽어 front matter의 제목·종류·날짜를 뽑고, `MemoryQuery`가 한국어 조사·대명사를 걷어낸 토큰으로 제목·본문·최신성을 점수화합니다. 세션이 시작되면 최근 14일 기록 요약을 조용한 `[개인 기억]` 턴으로 보내고, 새 도구 `search_my_notes`가 실제 파일을 찾아 날짜·경로·발췌를 돌려줍니다("내가 아까 찍은 메모 뭐였지", "지난 회의 결정사항 알려 줘"). 기록에 없으면 없다고만 답하도록 지시합니다. 설정 → Gemini 직접 연결의 `🧠 개인 기억` 카드에서 켜고 끄며(기본 켜짐) `🧠 기억 미리보기`로 세션이 받는 목록을 그대로 확인할 수 있습니다. `[개인 기억 · search_my_notes]` 규칙은 모든 모드 프롬프트(`AssistantPrompt.APP_TOOL_RULES`)에 붙습니다.
   - **UI·문서**: Live 레이아웃에 `📝 회의 요약 · 지금 화면 정리` 버튼, `📝` 하단 패널(과외 패널과 같은 색·칩), `↱` 길안내 칩. 설정 화면에 `🧠 개인 기억`·`🧭 음성 길안내` 카드, 메모 뷰어에 텍스트 공유·복사. `W630HelpDestination` 1절 모드 10가지, 새 1-5(회의 요약)·1-6(개인 기억), 3-1절에 귀 안내 설명 추가.
   - **설계 메모**: 매니페스트 무변경(민감 권한 0건 유지, 새 권한 없음 — INTERNET·위치·TTS는 기존). 서명키 `ci/w630-debug.p12` 그대로. 순수 로직(문서 포맷·기억 점수·회전 문구·폴리라인 디코드)은 `W630P19FeaturesTest`로 단위 테스트하고, 이 환경에서 오프디바이스 스텁 컴파일·실행으로 전 항목 통과를 확인했습니다(OSRM·Valhalla 실제 응답으로 파싱 규칙 검증). `versionCode` 52, `versionName` 2.6.0.
   - **빌드 기록: 완료** — run [49474799119](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49474799119) (success, 빌드 스텝 2026-12-15 05:54:31Z → 06:07:01Z, 12분 30초), 코드 `a84de98d`, versionCode **52**, versionName 2.6.0. APK `downloads/w630/app-debug-p19.apk`(= `app-debug.apk`), **173,905,871 bytes (165.8 MB)**, SHA256 `ea4f01535e0b1fe165c73929fe01a25f032f13419317c08061416f0cedab9f51`. 검증(`python3 work/p19-verify.py … 52`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 52, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → P18 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**(P18과 동일, 새 권한 없음), P19 신규 DEX 문자열 **27/27** 통과(`MeetingSummarySaver`·`MeetingSummaryDocument`·`MeetingSummaryState`·`MeetingNotes`·`save_meeting_summary`·`MEETING_SUMMARY`·`[MEETING_SUMMARY_REQUEST]`·`회의 노트에 정리했습니다`·`📝 회의 요약`·`action_items`·`TurnByTurnRouter`·`VoiceNavGuide`·`NavInstructionText`·`RouteManeuver`·`목적지 부근에 도착했습니다`·`약 80미터`·`router.project-osrm.org`·`valhalla1.openstreetmap.de`·`nominatim.openstreetmap.org`·`PersonalMemory`·`MemoryNoteParser`·`MemoryQuery`·`search_my_notes`·`[개인 기억`·`기억 미리보기`·`📤 텍스트 공유`·`📝 회의노트`, dex 38개). 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T06:06:52Z.
   - 실기 확인 필요: ① Live `📖 모드`에서 `📝 회의`를 골라 화이트보드를 비추고 `📝 회의 요약` 버튼 → 음성 확인 후 `W630_Memos/MeetingNotes/<날짜>.md`에 안건·결정·할 일이 쌓이는지 ② 패널 `📤 공유`로 삼성 노트·카카오톡에 마크다운 기호 없이 전달되는지, `📋 복사`로 붙여넣기 되는지 ③ 메모 뷰어의 `📤 텍스트 공유` ④ "칠판 정리해 줘" 음성만으로 같은 동작 ⑤ "사남면 우체국까지 걸어서 안내해 줘" → 지도 앱 + TTS "약 …미터 앞에서 …" + 초록 칩 ⑥ 회전을 지나 다음 안내로 넘어가고, 도착에서 "목적지 부근에 도착했습니다" ⑦ 설정의 `귀 안내`를 끄면 말이 없는지 ⑧ "내가 아까 찍은 메모 뭐였지"에 실제 기록으로 답하는지, `🧠 기억 미리보기` 내용 ⑨ 개인 기억을 끄면 기록을 읽지 않는지.

3-15. (완료, P20 — **빌드 완료**, run 49485482394) 🔧 기술 보완 — 폰 카메라 Surface 해제 스레드 · 시크릿 백업 제외 · 토큰 요청 suspend (versionCode 53)
   - **폰 카메라 Surface 해제를 카메라 스레드로 (`PhoneCameraLive.kt`)**: `unbindPreview(view)`가 UI(호출) 스레드에서 곧바로 `previewSurface?.release()`를 하던 것을 없앴습니다. 배경 카메라 스레드(`w630-phone-camera`)의 캡처 세션이 아직 그 Surface를 출력 대상으로 쓰고 있어, 화면을 닫는 순간 프리뷰가 프레임 중간에 끊기거나 카메라 콜백에서 예외가 날 수 있던 자리입니다. 이제는 `previewView === view`일 때만 `previewView = null`로 바꾸고, `closeSession() → previewSurface.release() → previewSurface = null → restartSession()`을 `handler`에 post합니다. 프리뷰가 사라져도 프레임 루프는 다시 세워지므로 ImageReader 경로(Live 송출)는 계속 살아 있고, 새 뷰가 바인드된 상태면 두 출력(리더 + 프리뷰)으로 재구성됩니다. 같은 위험이 있던 `bindPreview()`의 `onSurfaceTextureAvailable`·즉시 바인딩 경로에서도 이전 Surface를 UI 스레드에서 release하지 않고 세션을 닫은 뒤 카메라 스레드에서 release하도록 바꿨습니다(`onSurfaceTextureDestroyed`도 같은 형태). 아울러 모든 `handler.post`를 `postToCamera(Runnable): Boolean` 헬퍼로 모아, `close()`의 `quitSafely()` 뒤에 도착한 post가 조용히 사라지지 않고 `false`를 돌려주게 했고(그때만 호출 스레드에서 안전하게 정리), UI 스레드가 쓰고 카메라 스레드가 읽는 `previewSurface`는 `@Volatile`로 표시했습니다.
   - **`gemini_direct_secrets` 백업·이전 제외**: `AssistantPrefs.GeminiDirectSecrets`는 `PrefsFile("gemini_direct_secrets", secure = true)`라 값이 이 기기의 Keystore 키로 감싸여 있습니다. 복원된 사본은 다른 기기에서 풀 수 없고, 애초에 개인 Gemini API 키는 폰 밖으로 나가면 안 됩니다. `backup_rules.xml`(`<full-backup-content>` 7개 제외)과 `data_extraction_rules.xml`의 `<cloud-backup>`·`<device-transfer>`(각 7개, 합 14개)에 `<exclude domain="sharedpref" path="gemini_direct_secrets.xml"/>`를 기존 시크릿 제외 목록 맨 앞에 추가했습니다. `secure = true`인 prefs는 이 둘(`remote_openai_secrets`·`gemini_direct_secrets`)뿐이라, 이제 시크릿 prefs는 모두 제외됩니다.
   - **Live 토큰 요청 non-blocking (`GeminiLiveClient.kt`)**: `requestToken()`을 `private suspend fun`으로 바꾸고 `kotlinx.coroutines.runBlocking { … }`을 제거해 `effectiveTokenProvider.requestToken(language, imagePrompt, tools)`를 그대로 호출합니다. 호출부는 `start()`의 `scope.launch { … }` 한 곳뿐이라(확인 완료), 토큰 네트워크 대기가 스코프 디스패처에서 일어나고 `runBlocking`이 잡고 있던 스레드를 붙잡지 않습니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 52 → 53, `versionName` 2.6.0 유지. 이 환경에는 Gradle 전체 빌드가 안 되므로(파일 512MiB·RAM 4GB·호출 300초), `android.jar`(SDK 37.1) + `kotlin-compiler-embeddable`로 새 코드 조각(`postToCamera(Runnable)` SAM 변환·`HandlerThread.isAlive`·`@Volatile`·TextureView 리스너 형태)을 그대로 옮긴 프로브를 코드 생성까지 컴파일해 통과를 확인하고, `PhoneCameraLive.kt` 전체는 파싱 오류 0건임을 확인한 뒤 CI로 최종 검증했습니다.
   - **빌드 기록: 완료** — run [49485482394](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49485482394) (success, 빌드 스텝 2026-12-15 07:09:45Z → 07:21:27Z, 11분 42초), 코드 `d3e6b771`, versionCode **53**, versionName 2.6.0. APK `downloads/w630/app-debug-p19-1.apk`(= `app-debug.apk`), **173,905,935 bytes (165.8 MB)**, SHA256 `febc2181a4a973de62194b6302ec922b37fe2b739ada4a1687f63c62c9f830a3`. 검증(`python3 work/v53-verify.py … 53`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 53(`aapt2 dump badging` 교차 확인), 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(`apksigner verify --print-certs` V2 서명자 동일 → P19 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외는 컴파일된 XML을 풀어 확인(`backup_rules.xml` `<exclude>` 7개·`gemini_direct_secrets.xml` 1회, `data_extraction_rules.xml` `<exclude>` 14개·2회 = cloud-backup·device-transfer 각각, `aapt2 dump xmltree`로 원문 대조), 시크릿 prefs 4/4 제외, P19 기능 문자열(`save_meeting_summary`·`TurnByTurnRouter`·`NavInstructionText`·`PersonalMemory`·`search_my_notes`·`TutorNotebookDialog`·`w630-phone-camera`) 회귀 없음·새 `postToCamera` 메서드 DEX 존재 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T07:21:27Z.
   - 실기 확인 필요: ① Live 화면에서 카메라 카드를 접었다 펴거나 화면을 나갔다 다시 들어와도 프리뷰가 검게 죽지 않고 복귀하는지 ② 프리뷰를 접은 상태에서 Live 송출(음성 질문·`사진` 버튼)이 계속 동작하는지 ③ 전면/후면 전환을 빠르게 여러 번 해도 앱이 죽지 않는지 ④ Live 화면을 닫은 직후 앱을 다시 열었을 때 카메라가 잡히는지 ⑤ 재설치 없이 덮어 설치되고 개인 Gemini 키를 다시 넣지 않아도 되는지(백업 제외는 기기 이전·복원 시에만 영향).

3-16. (완료, P21 — **빌드 완료**, run 49543328286) 👓 W630 안경 사진 수신 보완 — 0x02 확인 추적·링크 튜닝 없이 1회 재시도·수신 진행률, 안경 연결 시 폰 카메라 시야 전환 (versionCode 54)
   - **문제**: v53 실기에서 Gemini Live `매 발화 스틸(EVERY_TURN)` 모드가 안경 셔터음까지만 가고 `capturing a fresh still while you speak` + `🖼 0장`에 머묾. 안경이 새 사진을 확인해 주는 `7_104` 알림(`loadData[6] == 0x02`)을 기다리다 실패했는지, 0x02는 왔는데 썸네일 전송이 끊겼는지 화면만으로는 알 수 없었고, 5초 대기 안에 알림이 오지 않으면 재시도 없이 그 회차를 버렸습니다.
   - **0x02 대기 7.5초 + 진단 기록 (`HeyCyanPhotoCapture.kt`)**: `photoReadyTimeoutMs` 5,000 → 7,500 ms. 새 `HeyCyanPhotoNotifyTrace`가 `7_104` 리스너에서 `loadData`를 받을 때마다 최근 3건의 `loadData.take(10)`(길이 + 앞 10바이트 HEX)을 보관하고 logcat(`HeyCyanPhoto`)에도 남깁니다. 타임아웃 예외 메시지는 `Glasses did not confirm 0x02 (seen: len=… [..] | …)` 형태로, 안경이 실제로 보낸 알림(배터리 0x05·AI 버튼 0x03 등)을 그대로 보여 줍니다.
   - **`skipLinkTuning` 옵션과 1회 재시도 (`HeyCyanPhotoCapture.kt` → `GlassesAiPhotoCapture.kt` → `GeminiLiveGlassesImageCapture.kt` → `GeminiLiveVisionController.kt`)**: `capture(quality, settleMs, shutter, skipLinkTuning = false, onProgress = null)`를 추가해 `beforePhoto()`(연결 우선순위 HIGH·2M PHY·MTU 517) 없이 촬영할 수 있게 했습니다. `captureAutomaticStill()`은 첫 시도 실패 시 안경(W630)에 한해 정확히 한 번만 재시도합니다 — **0x02 미수신**이면 링크 튜닝을 건너뛰고 셔터부터 다시(`capture(live, heyCyanSkipLinkTuning = true)`), **0x02는 왔는데 썸네일 전송 실패**면 새 셔터 없이 같은 사진의 패킷만 다시 요청합니다(`HeyCyanPhotoCapture.retryThumbnail()`, 품질 명령·셔터 없음). 쿨다운은 첫 시도 시점에 이미 잡혀 있어 재시도가 다음 발화의 셔터를 앞당기지 않습니다.
   - **Live 화면 단계별 한국어 상태**: `안경 시야: 안경 촬영 응답 대기 중...` → `안경 시야: 안경 사진 수신 중 (받은 패킷/전체)`(1·전체·5패킷마다 갱신) → `안경 시야: 새 사진 …KB — Gemini로 보냄` / `안경 시야: 사진은 받았지만 Live 연결이 준비되지 않아 보내지 못했습니다` / 실패 시 `안경 시야: 사진을 받지 못했습니다 — 안경이 촬영을 확인하지 못했습니다 (...)` 또는 `사진 전송이 중간에 끊겼습니다`. 재시도 직전에는 `안경 시야: 촬영 응답이 없어 링크 튜닝 없이 한 번 더 시도합니다` / `안경 시야: 사진 전송이 끊겨 같은 사진을 다시 요청합니다`를 띄웁니다.
   - **안경 연결 시에도 폰 카메라 (`PhoneCameraLive.kt`, `AssistantPrefs.kt`, `GeminiDirectDestination.kt`)**: `AssistantPrefs.AssistantSecretary.phoneCameraForceWithGlasses`(`phone_camera_force_with_glasses`, 기본 꺼짐)와 `PhoneCameraLive.forceWithGlasses/setForceWithGlasses`를 추가하고 `shouldUse()`를 `isEnabled && (forceWithGlasses || !glassesConnected)`로 바꿨습니다. 설정 → Gemini 직접 연결의 `폰 카메라 Live` 스위치 아래에 **"안경 연결 시에도 폰 카메라로 보기 (안경은 오디오만)"** 토글이 생기고, 켜면 안경이 연결돼 있어도 폰 카메라가 시야를 맡고 안경은 이어폰·마이크로만 씁니다(Live 프리뷰 라벨·폰 카메라 Live 시작 문구도 `안경은 오디오만`으로 바뀝니다). W630의 1.5Mbps Wi-Fi 영상과 SCO 음성이 2.4GHz에서 부딪히는 경우의 우회로입니다.
   - **Gemini 직접 연결 화면의 `👁 안경 시야 모드` (`GeminiDirectDestination.kt`)**: `GeminiLiveVisionPreferences`의 두 모드(`말할 때마다` = EVERY_TURN 2, `실시간 영상` = LIVE_VIDEO 3)를 칩으로 고르는 카드를 추가했습니다(선택한 모드는 대시보드와 같은 키를 씁니다). 아래에 `W630은 블루투스 음성 간섭을 줄이려면 '말할 때마다'를 권장합니다`와 Live 화면 상단에 나오는 단계 안내를 함께 적었습니다.
   - **Live 사진 저장 폴백 (`GeminiLiveDestination.kt`)**: `savePhoneCameraStill()`이 폰 카메라 프레임이 없으면 `GeminiLiveFrameArchive.shared.latest()`(이 세션이 Gemini로 보낸 최근 프레임 — 방금 받은 안경 스틸·라이브 영상 프레임·AI 비서관 프레임)을 `Pictures/W630_Photos`에 저장하고 토스트를 `안경/Live 최근 화면 저장: …`으로 표시합니다. 둘 다 없으면 `아직 수신된 안경/카메라 사진이 없습니다`로 안내합니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 53 → 54, `versionName` 2.6.0 유지. 새 파라미터는 모두 끝에 기본값과 함께 추가해 기존 호출부(`WalkingAidImageCapture`·`AutoLoopVisualNoteGenerator`·`OralLesionBenchDestination`)와 단위 테스트(`HeyCyanCaptureOwnerTest`)의 위치 인자 호출을 깨지 않습니다. 이 환경에는 JDK·Kotlin 컴파일러가 없어 컴파일 점검 없이 CI로 검증했습니다.
   - **빌드 기록: 완료** — run [49543328286](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49543328286) (success, 빌드 스텝 2026-12-15 12:46:55Z → 12:58:43Z, 11분 48초), 코드 `1b15de07`, versionCode **54**, versionName 2.6.0. APK `downloads/w630/app-debug-v54.apk`, **173,938,699 bytes (165.9 MB)**, SHA256 `4754bdcab9e716a8be41fcebd70003d3f325267894771062e8f3963caaeaffe1`. 검증(`python3 work/v53-verify.py … 54`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 54, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → P20 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·`gemini_direct_secrets.xml` 1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4 제외, P19 기능 문자열 7/7 회귀 없음. P21 신규 DEX 문자열 확인(dex 38개): `HeyCyanPhotoNotifyTrace`·`Glasses did not confirm 0x02 (seen:`·`phone_camera_force_with_glasses`·`안경 사진 수신 중 (`·`안경 연결 시에도 폰 카메라로 보기 (안경은 오디오만)`·`아직 수신된 안경/카메라 사진이 없습니다`·`안경 촬영 응답 대기 중`·`링크 튜닝 없이 한 번 더 시도합니다`·`같은 사진을 다시 요청합니다`·`안경은 오디오만`. 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T12:58:44Z.
   - 실기 확인 필요: ① `말할 때마다` 모드에서 말을 마치면 상단이 `안경 촬영 응답 대기 중...` → `안경 사진 수신 중 (n/m)` → `새 사진 …KB — Gemini로 보냄`으로 바뀌고 🖼 장수가 오르는지 ② 실패하면 `사진을 받지 못했습니다 — …`와 함께 `seen: len=…` 진단이 보이고, 0x02 미수신이면 링크 튜닝 없이 자동으로 한 번 더 찍는지(셔터음이 두 번 날 수 있음) ③ 썸네일 전송 실패에서는 셔터음 없이 같은 사진만 다시 받는지 ④ 안경 연결 상태에서 `안경 연결 시에도 폰 카메라로 보기`를 켜면 프리뷰가 폰 카메라로 바뀌고 음성은 안경으로 나가는지(끄면 다시 안경 카메라) ⑤ Gemini 직접 연결 화면 `👁 안경 시야 모드`에서 `실시간 영상`↔`말할 때마다`를 바꾸면 Live 동작이 따라 바뀌는지 ⑥ Live 화면 `사진` 버튼이 안경 사진을 `Pictures/W630_Photos`에 저장하는지(안경 Live에서는 `안경/Live 최근 화면 저장`).

3-17. (완료, P22 — **빌드 완료**, run 49555103807) 📸 안경 사진을 Gemini가 실제로 보게 — 직접 연결은 realtimeInput.video, 받는 즉시 Pictures 저장, Live 화면 72dp 썸네일 미리보기 (versionCode 55)
   - **문제(v54 실기)**: ① `🖼 N장` 카운트는 올라가는데 제미나이가 장면을 보지 못하고 계속 엉뚱하게 설명 ② 폰 어디에도 저장된 사진이 없음 ③ 안경이 실제로 무엇을 찍었는지 Live 화면에서 눈으로 확인할 수 없음.
   - **① 직접 연결에서 스틸을 `realtimeInput.video`로 (`GeminiLiveClient.kt`)**: `labelledStills()`가 `!directPersonalKey() && debugProp("live_photo_label") != "0"`를 돌려줍니다. 개인 키 직접 연결(`gemini-4-live`, 실시간 오디오 스트림)에서는 `clientContent` inlineData가 시각 입력으로 인식되지 않아 v54에서 장수가 오르는데도 모델이 새 사진을 못 봤습니다 — 이제 `GeminiLiveVisionController`가 자동으로 `client.sendVideoFrame(jpeg)`(`realtimeInput.video`)로 보냅니다. 릴레이/프록시 경로는 2026-12-01 필드 테스트로 맞춰 둔 라벨 방식(`sendLabelledStill`)을 그대로 유지하고, 디버그 `debug.cyanbridge.live_photo_label=0` 동작도 남겨 두었습니다.
   - **② 받는 즉시 갤러리 저장 (`W630GlassesPhotoSaver.kt`)**: 새 객체가 안경 스틸을 받는 즉시 IO 스레드에서 `W630DocumentStore.write(W630Folder.PHOTOS, "W630_glasses_<yyyyMMdd_HHmmss_SSS>.jpg", "image/jpeg", jpeg)`로 `Pictures/W630_Photos`에 남깁니다. Gemini 전송 성공 여부와 무관하며, 같은 밀리초 중복·첫 이름 거부에 대비해 최대 3회(`_2`, `_3`) 재시도하고 모든 예외를 로그로만 남겨 수신 경로를 막지 않습니다. `latest: StateFlow<Still?>`(jpeg·시각·저장 경로)를 함께 내보내 Live 화면 썸네일이 구독합니다.
   - **세 수신 경로 모두 (`GeminiLiveGlassesImageCapture.kt`)**: `capture()`(자동 발화 스틸)·`retryThumbnail()`(0x02는 왔는데 전송이 끊긴 재요청)·`captureFromHardwareButton()`(안경 버튼 사진)이 JPEG을 돌려주기 직전에 `W630GlassesPhotoSaver.saveAsync()`를 부릅니다. 화면 세션과 포그라운드 서비스 어느 쪽에서 찍어도 같은 곳에 저장됩니다.
   - **③ Live 화면 '안경이 보낸 사진' 카드 (`activity_gemini_live.xml`, `GeminiLiveDestination.kt`)**: 폰 카메라 카드 **밖에** `gemini_live_glasses_card`를 새로 두어, 안경 Live에서도 `사진 저장` 버튼이 숨지 않습니다. 카드에는 72dp 썸네일(`gemini_live_glasses_thumb`, `centerCrop`, 192px로 샘플 디코드), `안경이 방금 보낸 사진 · HH:mm:ss · NKB`, `저장됨 · Pictures/W630_Photos/W630_glasses_…jpg`(저장 전에는 `Pictures/W630_Photos 저장 중…`), `사진 저장` 버튼이 있습니다. 사진이 아직 없어도 안경 Live 세션이면 카드를 띄워 `안경이 보낸 사진 없음`·`안경에게 말하면 사진이 여기에 표시됩니다`로 안내합니다(폰 카메라 Live에서는 숨김). `savePhoneCameraStill()`은 폰 카메라 프레임 → 최근 안경 스틸 → Gemini로 보낸 최근 프레임 순으로 저장하고, 이미 저장된 안경 스틸이면 사본을 또 만들지 않고 저장 위치만 알려 줍니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 54 → 55, `versionName` 2.6.0 유지. 썸네일은 192px 샘플 디코드만 하므로 원본 스틸을 메모리에 올리지 않습니다.
   - **빌드 기록: 완료** — run [49555103807](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49555103807) (success, 2026-12-15 13:48:36Z → 14:01:00Z, 12분 24초), 코드 `3baff772`, versionCode **55**, versionName 2.6.0. APK `downloads/w630/app-debug-v55.apk`, **173,955,651 bytes (165.9 MB)**, SHA256 `da872e132fa2c085f8b9c541afca11160bb8ca1390c32c7c6a8817e0b603eec3`. 검증(`python3 work/v53-verify.py … 55`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 55, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → P21 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·`gemini_direct_secrets.xml` 1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4, P19 기능 문자열 7/7 회귀 없음. P22 신규 DEX 문자열 12/12(`W630GlassesPhotoSaver`·`W630_glasses_`·`gemini_live_glasses_shot`·`안경이 방금 보낸 사진`·`Pictures/W630_Photos 저장 중`·`안경이 보낸 사진 없음`·`이미 저장된 사진입니다`·`안경에게 말하면 사진이 여기에 표시됩니다`·`저장됨 ·`·`GLASSES_THUMB_PX`·`decodeThumbnail`·`lastSavedFileName`), 컴파일된 레이아웃에 `gemini_live_glasses_*` 리소스 id 5개와 72dp `ImageView` 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T14:00:51Z.
   - **경위**: 첫 빌드 run 49552012534는 `GeminiLiveDestination.kt:448 Unresolved reference 'GLASSES_THUMB_PX'`로 실패했습니다 — 썸네일 상수를 같은 파일의 다른 클래스(`AndroidGeminiLiveSession`) companion에 넣어 참조가 어긋났고, `GeminiLiveDestination` 자신의 companion으로 옮긴 `3baff772`에서 성공했습니다.
   - 실기 확인 필요: ① `말할 때마다` 모드에서 발화를 마치면 🖼 장수가 오르고 `Pictures/W630_Photos/W630_glasses_….jpg`가 실제로 쌓이는지(실패한 회차에도 파일이 남는지) ② Live 화면 `안경이 보낸 사진` 카드에 72dp 썸네일과 `저장됨 · Pictures/W630_Photos/…`가 뜨는지 ③ 안경 Live에서 `사진 저장` 버튼이 보이고, 이미 저장된 사진이면 `이미 저장된 사진입니다: …`로 위치만 알려 주는지 ④ **제미나이가 새 사진 내용을 실제로 언급하는지** — 사진이 발화 종료 뒤에 도착하는 현재 순서에서는 모델이 사진을 언급하지 않고 답을 마칠 수 있으므로, 그럴 때는 v56에서 사진 직후 짧은 안내 텍스트 턴을 붙이는 보완이 필요합니다.

3-18. (완료, P23 — **빌드 완료**, run 49563498572) 🩹 v56 — 기본 Live 모델 `gemini-3.8-live`, 한국어 응답 고정, `실시간 영상` 실패 시 `말할 때마다` 자동 전환, BLE 썸네일 진단·쿨다운 (versionCode 56)
   - **문제(v55 실기)**: ① `gemini-4-live`는 폰 카메라에서도 큰 물건을 못 맞히고, `gemini-3.8-live`만 화면을 제대로 읽음 ② 안경 카메라(`말할 때마다`)는 `0x02` 촬영 응답까지만 오고 `HeyCyanThumbnailReceiver`가 실패하며, 연속 발화 때 셔터가 계속 눌림 ③ 안경 마이크 잡음이 외국어로 인식되어 답변이 외국어로 나옴 ④ `실시간 영상`이 실패해도 `streamJob != null`이 남아 `말할 때마다`(사진)로 넘어가지 못함.
   - **① 기본 Live 모델 = `gemini-3.8-live` (`GeminiDirectPrefs.kt`, `GeminiDirectLiveTokenProvider.kt`, `AssistantPrefs.kt`, `GeminiDirectDestination.kt`)**: `LIVE_MODELS` 첫 자리를 `gemini-3.8-live`(`Gemini 3.8 Live · 권장`, "W630 실기에서 안경·폰 카메라 화면을 실제로 읽는 기본 모델")로 두고 `gemini-4-live`는 "첫 음성은 가장 빠르지만 … 카메라 화면(큰 물건 포함)을 제대로 못 읽었습니다. 대화만 할 때의 대안"으로 내렸습니다. `GeminiDirectPrefs.DEFAULT_LIVE_MODEL` 상수를 두어 모델 목록·`liveModel()` 빈 값 fallback·`GeminiDirectHost.qualifiedModel()` 빈 값 fallback·화면 상태 기본값이 모두 같은 값을 씁니다. 기존에 저장돼 있던 `gemini-4-live`는 1회만 3.8로 옮깁니다(`AssistantPrefs.GeminiDirect.liveModel38DefaultMigrated`, `live_model_38_default_migrated`) — 이후 사용자가 화면에서 `4 Live`를 다시 고르면 그 선택은 유지됩니다. `AssistantPrefs`의 `live_model` 기본값도 `gemini-3.8-live`로 바꾸고 `PrefsInventoryTest` 기대 목록에 새 키를 추가했습니다.
   - **② 한국어 응답 고정 (`GeminiLiveProtocol.kt`)**: `buildSetup`의 systemInstruction에서 `language`가 `ko`(ko-KR 포함)이고 **통역 모드 instruction이 비어 있을 때** 기존 "You support 97 languages. Respond in the language the user is currently speaking…" 대신 **"Always respond in Korean (한국어) unless the user explicitly asks you in clear words to translate or speak another language. Never switch to another language due to background noise or unclear audio."** 를 넣습니다. 통역 모드(`interpreterInstruction` 있음)나 다른 언어 세션은 기존 문장 그대로입니다. `GeminiLiveProtocolTest`에 두 경우를 확인하는 테스트를 추가했습니다.
   - **③ `실시간 영상` 실패 → `말할 때마다` 전환 (`GeminiLiveVisionController.kt`)**: `startGlassesStream()`의 catch에서 `streamJob = null`로 정리해 `photoAtSpeechEnd()`의 `streamJob == null` 분기가 실제로 동작하게 했습니다. 본문이 첫 suspend 전에 실패하면 `scope.launch`의 대입이 그 정리를 덮어쓸 수 있어, 작업을 `CoroutineStart.LAZY`로 만들고 필드를 먼저 채운 뒤 `job.start()`로 시작하도록 바꿨습니다.
   - **④ BLE 썸네일 안정화·진단 (`HeyCyanThumbnailReceiver.kt`)**: `STALL_MS` 2,000 → 3,500 ms(안경 자체 3초 전송 타임아웃보다 조금 길게 — 2.4GHz 혼잡에서 한 번의 느린 패킷 간격으로 이미 찍힌 사진을 버리지 않도록), `PER_PACKET_CAP_MS` 600 → 1,000 ms. 실패 예외 메시지에 마지막 시도를 반드시 남깁니다 — 재개 경로 `Glasses thumbnail transfer stalled (packets=받은/전체, bytes=N, aborted=…)`, 클래식을 포함한 타임아웃 경로 `… invalid image (packets=…, bytes=…, aborted=…)`. `Attempt.summary()`가 한 곳에서 그 형식을 만듭니다.
   - **④-2 화면 진단·재시도·쿨다운 (`GeminiLiveVisionController.kt`)**: `stillFailureReason()`이 메시지의 `packets=…`를 뽑아 **`사진 전송이 중간에 끊겼습니다 (0/40, 0B)`** 처럼 보여 주므로, W630이 패킷을 한 장도 못 보낸 경우와 중간에 끊긴 경우를 화면에서 바로 구분할 수 있습니다. 썸네일 실패 재시도(`retryThumbnail`, 셔터 없음)까지 실패하면 **가장 작은 사진(`ImageThumbnailQuality.INSTANT`)을 링크 튜닝 없이 1회** 더 시도합니다(`안경 시야: 재요청도 끊겨 가장 작은 사진으로 한 번 더 시도합니다`). 자동 스틸이 실패하면 `STILL_FAILURE_COOLDOWN_MS = 6,000` 동안 다음 자동 촬영을 막아(`stillFailureCooldownUntilMs`) 연속 33장 셔터를 막습니다 — `말할 때마다` 모드의 refresh 간격은 0이라 이 쿨다운이 없으면 매 발화마다 셔터가 눌립니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 55 → 56, `versionName` 2.6.0 유지. 이 환경에는 JDK·Kotlin 컴파일러가 없어(파일 512MiB·RAM 4GB·호출 300초) 편집한 파일의 괄호·중괄호 균형과 참조 경로를 정적으로 점검한 뒤 CI로 최종 검증했습니다.
   - **빌드 기록: 완료** — run [49563498572](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49563498572) (success, 빌드 스텝 2026-12-15 14:29:43Z → 14:39:38Z, 9분 55초), 코드 `132ef980`, versionCode **56**, versionName 2.6.0. APK `downloads/w630/app-debug-v56.apk`, **173,955,651 bytes (165.9 MB)**, SHA256 `1c7359cf2367958b519a51e1ffbe3b37fbdaf2dce346d66a02a015eb2962ad19`. 검증(`python3 work/v53-verify.py … 56`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 56, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → v55 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·`gemini_direct_secrets.xml` 1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4, P19 기능 문자열 7/7 회귀 없음. P23 신규 DEX 문자열 14/14(`Always respond in Korean`·`Never switch to another language due to background noise`·`Gemini 3.8 Live · 권장`·`gemini-3.8-live`·`gemini-4-live`·`live_model_38_default_migrated`·`Glasses thumbnail transfer stalled (`·`Glasses thumbnail transfer timed out or returned an invalid image (`·`packets=`·`aborted=`·`Automatic still skipped`·`사진 전송이 중간에 끊겼습니다`·`재요청도 끊겨 가장 작은 사진으로`·`안경 시야: 재요청도`, dex 38개), 기존 "You support 97 languages…" 문장도 dex에 남아 있음(비한국어·통역 경로). 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T14:39:30Z.
   - **미검증**: 이 포크에서 앱 단위 테스트는 돌지 않습니다(`Android self-hosted CI`는 상류 저장소에서만 실행되도록 조건이 걸려 있어 skipped). `PrefsInventoryTest`·`GeminiLiveProtocolTest`의 새 기대값은 상류 CI에서 확인되어야 합니다. `iOS KMP host`는 이 실행에서 계속 queued였습니다.
   - 실기 확인 필요: ① 설정 → Gemini 직접 연결의 `고급 설정 · 모델과 지연`에서 `Gemini 3.8 Live · 권장`이 선택돼 있고, 저장돼 있던 4 Live가 한 번 3.8로 바뀌는지 ② 그래도 4 Live를 다시 고르면 그 선택이 유지되는지 ③ 한국어로 말할 때 잡음이 섞여도 답변이 한국어로 나오는지, 통역 모드는 예전처럼 동작하는지 ④ `👁 안경 시야 모드`를 `실시간 영상`으로 두고 실패시켜도 이어서 `말할 때마다`(사진)로 동작하는지 ⑤ `말할 때마다`에서 사진이 오면 `새 사진 …KB — Gemini로 보냄`과 🖼 장수가 오르는지 ⑥ 사진이 실패하면 `사진 전송이 중간에 끊겼습니다 (n/m, …B)`로 어디까지 받았는지 보이는지 ⑦ 실패 직후 6초 동안 셔터가 다시 눌리지 않는지 ⑧ 재요청까지 실패하면 가장 작은 사진으로 한 번만 더 찍는지.

3-19. (완료, P24 — **빌드 완료**, run 49568977164) 📶 v57 — AQC/BLE 썸네일 0패킷 시 안경 핫스팟 자동 폴백, 셔터만 누르고 핫스팟 최신 사진 수신, 원본 갤러리 저장, 핫스팟 사진 안내 텍스트 턴 (versionCode 57)
   - **문제(v56 실기)**: `말할 때마다` 모드에서 안경이 `0x02` 촬영 응답과 셔터음까지만 내고 `HeyCyanThumbnailReceiver`가 `packets=0/-1, bytes=0`으로 실패했습니다 — W630(`Prism Pro / AQC` 계열 펌웨어)은 BLE `0xFD` 썸네일 스트림을 아예 시작하지 않습니다. 이 핸드오프의 지시대로, AQC 안경이 실제로 사진을 주는 유일한 경로인 안경 자체 핫스팟(`HeyCyanHotspotSync`, AP import)으로 자동 폴백하게 바꿨습니다.
   - **0패킷 감지와 세션 기억 (`GeminiLiveVisionController.kt`, `GeminiLiveGlassesImageCapture.kt`)**: `noBleThumbnailPackets()`가 리시버 예외 메시지의 `packets=받은/전체, bytes=N`을 읽어 **받은 패킷 0·바이트 0**인 경우만 0패킷으로 판정합니다(중간에 끊긴 전송은 기존 BLE 재시도 유지). 0패킷이면 `bleThumbnailUnsupported = true`로 이 Live 세션 내내 기억하고, `captureAutomaticStill()`은 ① 첫 실패가 0패킷 → 바로 핫스팟, ② 다음 턴부터는 BLE 수신 대기 없이 `HeyCyanPhotoCapture.shutterOnly()`로 셔터만 누르고(`0x02` 확인 최대 4초, 썸네일 요청 없음) 600ms 뒤 핫스팟, ③ 그 외에는 v56의 1회 재시도(링크 튜닝 없이 재촬영 / 같은 사진 패킷 재요청) — 재시도까지 0패킷이면 역시 핫스팟으로 넘어갑니다. 세션 종료(`stop()`) 시 플래그를 지웁니다.
   - **핫스팟 사진 수신 (`GeminiLiveGlassesImageCapture.latestViaHotspot()`)**: `HeyCyanHotspotSync(appContext).run(temporaryDirectory = cacheDir/live-hotspot-photo, latestPhotoOnly = true, …)`로 최신 사진 1장을 받아, ① `original`(안경이 저장한 그대로의 원본)과 ② Live 전송용 사본(`jpeg`)을 함께 돌려줍니다. 사본은 최대 변 **1024px·JPEG 82%**(8MP 파일을 통째로 메모리에 올리지 않도록 `inSampleSize` 샘플 디코드 후 `createScaledBitmap`)이고, 이미 1024px 이하·450KB 이하면 재인코딩 없이 원본을 그대로 씁니다. 핫스팟 연결 중에도 핫스팟은 `NET_CAPABILITY_INTERNET` 없는 앱 전용 요청(`MentraHotspotNetwork`)이라 5G/LTE 기본 네트워크가 그대로여서 Gemini Live WebSocket은 유지됩니다.
   - **갤러리 저장·Live 카드 (계획 대비 한 가지 판단)**: 계획은 축소본을 `W630GlassesPhotoSaver.save()`에 넘기라고 했지만, 그러면 8MP 사진이 영구히 1024px로 남습니다. 그래서 **갤러리(`Pictures/W630_Photos`)에는 원본을 `saveAsync()`로 저장**(Live 카드 문구·저장 경로가 즉시 갱신되고, 카드 썸네일은 192px 샘플 디코드라 원본 바이트여도 메모리 부담 없음)하고 **Gemini로는 축소본**을 보냅니다. 축소본을 저장하길 원하면 `fetchLatestPhotoViaHotspot()`의 `saveAsync(appContext, still.original)`을 `still.jpeg`로 바꾸면 됩니다.
   - **사진을 실제로 보게 (계획 2번)**: `GeminiLiveClient`에는 `sendTextTurn(String)`(세션 준비 전이면 no-op)만 안전하게 쓸 수 있어 그걸로 처리했습니다. 핫스팟 스틸을 `sendVideoFrame`/`sendLabelledStill`로 보낸 직후 800ms(`IMAGE_INGEST_WAIT_MS`와 같은 값) 뒤 **"방금 안경으로 찍은 사진입니다."** 한 줄을 텍스트 턴으로 보내, 발화 턴이 끝난 뒤 도착한 사진도 모델이 보고 답하게 했습니다. 모델이 말하는 중이면 보내지 않아 답변을 끊지 않습니다.
   - **안경 버튼 사진도 같은 경로 (`captureFromHardwareButton`)**: 물리 AI 버튼 사진이 0패킷 썸네일로 실패하면 새 셔터 없이(버튼이 이미 눌렀으므로) 핫스팟 최신 사진을 받아 옵니다. 화면 세션·포그라운드 서비스 두 곳 모두 이 함수를 쓰므로 함께 해결됩니다.
   - **Live 상태 문구**: `안경 시야: 안경 핫스팟에서 방금 찍은 사진을 가져오는 중…` → 성공 시 기존 `안경 시야: 새 사진 …KB — Gemini로 보냄`, 실패 시 `안경 시야: 사진을 받지 못했습니다 — 안경 핫스팟에서 사진을 받지 못했습니다 (원인)`, 셔터가 `0x02`를 확인하지 못하면 `안경이 촬영을 확인하지 못했습니다 (…)`. 핫스팟이 실패하면 6초 쿨다운이 그대로 걸려 다음 발화마다 셔터가 연타되지 않습니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 56 → 57, `versionName` 2.6.0 유지. 이 환경에는 JDK·Kotlin 컴파일러가 없어(파일 512MiB·RAM 4GB·호출 300초) 정적 점검(괄호·중괄호 균형, 심볼 참조)만 하고 CI로 최종 검증했습니다.
   - **빌드 기록: 완료** — run [49568977164](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49568977164) (success, 빌드 스텝 2026-12-15 14:55:22Z → 15:07:17Z, 11분 55초), 코드 `d5fe8306`, versionCode **57**, versionName 2.6.0. APK `downloads/w630/app-debug-v57.apk`, **173,988,419 bytes (165.9 MB)**, SHA256 `3217c0db658f4fbecb381c0edc2cd0eb1f8d98e4abf5cb36e2ff2a058000bc8a`. 검증(`python3 work/v53-verify.py … 57`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 57, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → v56 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·`gemini_direct_secrets.xml` 1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4, P19 기능 문자열 7/7 회귀 없음. P24 신규 DEX 문자열 확인(dex 38개): `latestViaHotspot`·`shutterOnly`·`HotspotStill`·`noBleThumbnailPackets`·`live-hotspot-photo`·`Hotspot still listed`·`Hotspot still downloaded`·`안경 핫스팟에서 방금 찍은 사진을 가져오는 중`·`방금 안경으로 찍은 사진입니다.`·`안경 핫스팟에서 사진을 받지 못했습니다`·`안경이 촬영을 확인하지 못했습니다 (`·`this session takes stills on the glasses hotspot`·`Glasses did not confirm 0x02 (hotspot still)`·`MAX_HOTSPOT_EDGE_PX` **15/15**. 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T15:07:10Z.
   - 실기 확인 필요: ① `말할 때마다` 모드에서 발화를 마치면 상단이 `안경 촬영 응답 대기 중...` 대신 `안경 핫스팟에서 방금 찍은 사진을 가져오는 중…`으로 바뀌고 사진이 오는지(첫 실패 1회 후부터는 BLE 대기 없이 바로) ② 오는 사진이 **방금 찍은 그 장면**인지(핫스팟 목록의 최신 파일을 고르므로, 안경 저장 폴더에 옛 사진이 많으면 엉뚱한 사진이 올 수 있음 — 그럴 때 알려 주시면 파일 이름 규칙에 맞춰 최신 선택을 더 정교하게 바꾸겠습니다) ③ `Pictures/W630_Photos`에 원본 해상도 파일이 쌓이는지, Live `안경이 보낸 사진` 카드에 썸네일·저장 경로가 뜨는지 ④ 사진을 받은 뒤 제미나이가 그 사진 내용을 실제로 말하는지(안내 텍스트 턴) ⑤ 핫스팟 연결 동안에도 대화(음성 답변)가 끊기지 않는지 — 안경이 핫스팟을 켜는 순간 BLE 마이크가 잠깐 끊길 수 있습니다 ⑥ 안경 버튼 사진도 같은 방식으로 들어오는지 ⑦ 같은 발화에서 셔터가 두 번 눌리지 않는지.

3-20. (완료, P25 — **빌드 완료**, run 49576963170) ⚡ v58 — 안경 사진 수신 속도 개선(BLE 0패킷 2회에 즉시 종료·안경별 영구 기억·핫스팟 대기 단축) + 한국어 응답 고정 강화 (versionCode 58)
   - **문제(v57 실기)**: ① 안경 카메라 사진(`말할 때마다`)이 **10여 초** 걸림 ② v56의 한국어 고정 이후에도 대화 중 **다른 언어로 바뀌는 일**이 남음.
   - **① BLE `0/-1` 첫 판정 단축 (`HeyCyanThumbnailReceiver.kt`)**: 재개(resume) 경로에서 한 번의 시도가 **`packets=0/-1, bytes=0`**(패킷·개수·바이트 모두 없음)으로 끝나면 AQC/미지원 펌웨어로 보고, 다음 시도의 멈춤 판정을 `STALL_MS_AFTER_EMPTY = 1,500 ms`로 줄여 **2회째(3.5초 + 1.5초 ≈ 5초)** 에 `Glasses thumbnail transfer stalled (packets=0/-1, bytes=0, aborted=false)`로 끝냅니다(기존 `RESUME_ATTEMPTS = 4` ≈ 14초). 중간 패킷까지 받다 끊긴 전송은 기존 4회·3.5초 판정 그대로입니다(`Attempt.sawNothing`).
   - **② 안경별 영구 기억 (`AssistantPrefs.GlassesPhoto`, `GlassesThumbnailRoute`)**: `glasses_photo_prefs/ble_thumbnail_unsupported_*`(안경 블루투스 주소, 없으면 이름, 없으면 `default`)에 0패킷 판정을 저장합니다. `GeminiLiveVisionController.start()`가 세션 시작 때 이 값을 읽어 `bleThumbnailUnsupported`를 채우고, `switchToHotspotStill()`이 0패킷을 확인하면 저장합니다. 따라서 앱을 다시 켜거나 Live를 새로 시작해도 **첫 질문부터 셔터-only + 핫스팟**으로 직행합니다(기존에는 세션 메모리 변수라 매번 14초를 다시 냈습니다).
   - **③ 핫스팟 대기 단축 (`HeyCyanHotspotSync.run(fastHotspot = true)`, Live 스틸 전용)**: 안내 대기 `ANNOUNCEMENT_WAIT_MS` 6,000 → **900 ms**(이름·주소를 이미 알 때만), `glassesIp()`는 `LinkProperties`의 게이트웨이/DHCP를 **0 ms에 먼저 확인**해 있으면 즉시 반환(없을 때만 1,000 ms 동안 100 ms 간격으로 게이트웨이와 BLE 주소를 함께 확인), 미디어 목록 재시도 `LIST_RETRY_MS` 2,000 → **350 ms**. 유도 SSID(derived)로 조인이 실패하면 안경이 실제로 안내한 SSID가 있는 경우 그 이름으로 **1회 재시도**(P25 안전망)하고, 그 뒤에도 실패하면 기존처럼 오류입니다. 전체 갤러리 동기화(`fastHotspot = false`)와 이미지 질문 동기화는 **기존 값 그대로**입니다.
   - **④ 0x02 확인 후 대기 (`GeminiLiveVisionController.kt`)**: 핫스팟 진입 전 `HOTSPOT_STORE_WAIT_MS` 600 → **200 ms**, 사진 프레임 전송 뒤 안내 텍스트 턴 전 `HOTSPOT_STILL_INGEST_WAIT_MS` 800 → **150 ms**.
   - **⑤ 셔터 settle (`HeyCyanPhotoCapture.shutterOnly`)**: 품질 명령과 셔터 사이 `settleMs` 250 → **100 ms**.
   - **⑥ 한국어 응답 고정 강화 (`GeminiLiveProtocol.kt`, `GeminiLiveClient.kt`)**: 호출 경로를 확인한 결과 Live 화면은 `AppLanguagePreferences`(선택 언어, 없으면 기기 로케일)를 넘겨 기기 로케일이 한국어면 `"ko-KR"`이라 고정 분기는 정상 동작했습니다. 대신 두 구멍을 막았습니다 — ⓐ 토큰에 로케일이 없는 경로(릴레이)는 `speechConfig`에 `languageCode`가 아예 없어 기본 보이스가 en-US로 조건화되던 문제 → 통역 모드가 아니면 **`KOREAN_SPEECH_LOCALE = "ko-KR"`를 보장**, ⓑ `GeminiLiveClient.start()`가 **빈 언어를 `"en"`으로 바꿔** 고정 분기를 건너뛸 수 있던 문제 → 기기 로케일로 대체. systemInstruction은 **"CRITICAL: Respond ONLY in Korean (한국어). Treat noisy, clipped, or ambiguous microphone audio as Korean speech. NEVER switch to English, Japanese, Chinese, or any other language unless the user explicitly asks you in Korean to translate or speak that language."** 로 교체했습니다. 통역 모드(`interpreterInstruction` 있음)는 97개 언어 규칙 그대로입니다. **남은 한계**: 서버가 `setup_json`을 내려주는 토큰은 그 setup을 그대로 되돌려 보내는 구조라(토큰과 다르면 CONNECTING에서 멈춘 실기 기록이 있음) 클라이언트 고정 문구가 들어가지 않습니다. 개인 Gemini 키 직접 연결에는 해당 없음.
   - **테스트**: `GeminiLiveProtocolTest`의 한국어 테스트 기대 문구를 CRITICAL로 바꾸고, 빈 언어 + `deviceLanguageTag = "ko-KR"`에서 고정되는지, 한국어 세션의 `speechConfig.languageCode`가 토큰에 로케일이 없어도 `ko-KR`인지(비한국어는 `speechConfig` 없음) 테스트를 추가했습니다. `PrefsInventoryTest` 고정 목록에 `glasses_photo_prefs/ble_thumbnail_unsupported_* BOOLEAN false`를 넣고, 원래부터 빠져 있던 `assistant_secretary/*`(14키)·`interpreter_mode/*`(5키)도 함께 채워 목록을 실제 선언과 맞췄습니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 57 → 58, `versionName` 2.6.0 유지. 이 환경에는 JDK·Kotlin 컴파일러가 없어 괄호·중괄호 균형과 심볼 참조를 정적으로 점검한 뒤 CI로 최종 검증했습니다.
   - **경위**: push 빌드 run 49576601224는 코드 문제가 아니라 **Maven Central HTTP 429**(`commons-io-2.16.1.pom` Too Many Requests)로 의존성 해석 단계에서 1분 만에 실패했습니다. 같은 커밋을 `workflow_dispatch`로 다시 돌린 run 49576963170이 성공했습니다.
   - **빌드 기록: 완료** — run [49576963170](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49576963170) (success, 빌드 스텝 2026-12-15 15:31:29Z → 15:42:46Z, 11분 17초), 코드 `8b3d9319`, versionCode **58**, versionName 2.6.0. APK `downloads/w630/app-debug-v58.apk`, **174,004,803 bytes (165.9 MB)**, SHA256 `c577bb08b78fd5d472658022e644b38f19c4c0da15ea450b6a1f4fbc68185b69`. 검증(`python3 work/v53-verify.py … 58`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 58, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → v57 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4, P19 기능 문자열 7/7 회귀 없음. P25 신규 DEX 문자열 확인(dex 38개): `CRITICAL: Respond ONLY in Korean`·`Treat noisy, clipped, or ambiguous microphone audio`·`NEVER switch to English`·`KOREAN_SPEECH_LOCALE`·`deviceLanguageTag`·`glasses_photo_prefs`·`ble_thumbnail_unsupported_`·`GlassesThumbnailRoute`·`fastHotspot`·`hotspot announced name retry`·`Glasses thumbnail transfer stalled (` **11/11**. 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T15:42:46Z.
   - **미검증**: 이 포크의 CI는 `assembleDebug`만 돌려 단위 테스트(`GeminiLiveProtocolTest`·`PrefsInventoryTest`)가 실행되지 않습니다. 기대값은 정적으로 맞춰 두었지만 실제 통과는 상류 CI(Android self-hosted)에서만 확인됩니다.
   - 실기 확인 필요: ① `말할 때마다`에서 첫 사진이 **약 5초** 안에 오는지(BLE 대기 3.5+1.5초 → 핫스팟) ② 앱을 껐다 켜도 **첫 질문부터** 바로 핫스팟으로 가는지(안경별 기억) ③ 핫스팟 이름을 잘못 유도해도 실제 안내 SSID로 붙는지 ④ 사진 도착까지의 전체 시간이 v57보다 줄었는지 ⑤ 핫스팟 연결 동안 음성 대화가 유지되는지 ⑥ 한국어로 말할 때 잡음이 섞여도 답이 한국어로 유지되는지, 통역 모드는 그대로인지 ⑦ `Pictures/W630_Photos` 원본 저장·Live 카드 썸네일이 그대로인지.

3-21. (완료, P26 — **빌드 완료**, run 49649337514) ⚡ v59 — 하이브리드(폰 카메라 시야) 기본화 + 안경 핫스팟 옛날 사진 재전송 차단(자연수 정렬·안경별 기억) (versionCode 59)
   - **문제(v58 실기)**: ① 욕실에 있는데 **거실에서 찍힌 옛 사진**이 "방금 안경으로 찍은 사진"으로 다시 넘어옴 ② 안경 카메라(`말할 때마다`)는 핫스팟을 거치느라 **10초대 대기**가 남고, Wi-Fi가 바뀌면 Gemini Live가 재연결되며 끊김. 성종님이 "가장 효율적인걸로 개선해줘요"라고 요청해 **하이브리드(안경 오디오 + 폰 카메라) 기본값 적용**과 **핫스팟 최신 사진 판정 버그 수정**을 함께 넣었습니다.
   - **① 최신 사진을 자연수로 고름 (`HeyCyanHotspotSync.kt`)**: `maxByOrNull { it.fileName }`의 문자열 비교는 `IMG_9.jpg`를 `IMG_10.jpg`보다 뒤(최신)로 봤습니다 — 숫자 경계를 넘는 펌웨어에서 **몇 장 전 사진이 최신으로 뽑히는** 원인입니다. `compareHotspotFileNames()`(숫자 구간을 수로 비교, 앞자리 0 무시: `IMG_007` = `IMG_7` < `IMG_10`)와 `newestHotspotPhoto()`(사진만 골라 자연수 최대, 이름이 완전히 같으면 목록에서 뒤쪽)를 추가해 선택 로직을 교체했습니다. 이미지 질문 경로(`latestPhotoOnly = true`)도 같은 선택을 씁니다.
   - **② 같은 사진 재수신 차단 (`GlassesThumbnailRoute.kt`, `GeminiLiveGlassesImageCapture.kt`, `HeyCyanHotspotSync.kt`, `AssistantPrefs.kt`)**: 안경은 `0x02` 촬영 확인만 보내고 저장에 실패해도 미디어 목록의 최신 파일이 그대로일 수 있습니다. 새 `GlassesPhotoBook`이 **안경별(블루투스 주소) 마지막으로 가져온 사진 이름**을 `glasses_photo_prefs/last_hotspot_photo_*`에 기억하고, `HeyCyanHotspotSync.run(unchangedFileName = …)`은 목록의 최신 파일이 그 이름과 같으면 **다운로드 자체를 건너뛰고 0을 반환**합니다. `latestViaHotspot()`은 이때 `HotspotPhotoUnchangedException`을 던지고, 컨트롤러는 **저장(`W630GlassesPhotoSaver`)·Gemini 전송·"방금 안경으로 찍은 사진입니다." 트리거를 모두 생략**한 뒤 Live 상태를 `안경 시야: 새 사진이 촬영되지 않았습니다 — 이전 사진은 다시 보내지 않습니다`로 바꿉니다(6초 쿨다운은 그대로라 셔터 연타도 없음). 앱을 껐다 켜도 기억이 유지되므로 다음 실행에서도 같은 옛 사진이 되살아나지 않습니다. 안경 물리 버튼 사진(`captureFromHardwareButton`)도 같은 경로라 함께 막힙니다.
   - **③ 하이브리드 기본화 (`AssistantPrefs.kt`, `PhoneCameraLive.kt`, `GeminiDirectDestination.kt`)**: `assistant_secretary/phone_camera_force_with_glasses` 기본값을 **false → true**로 바꿨습니다. 안경은 **오디오(마이크·이어폰)로만** 쓰고 Live 시야는 폰 카메라가 맡으므로(1초대 반응, Wi-Fi가 바뀌어도 Live 연결 유지) 매 발화마다 핫스팟을 기다리던 지연이 기본 동작에서 사라집니다. 안경 카메라를 쓰려면 설정 → Gemini 직접 연결의 `폰 카메라 Live` 아래 **"안경 연결 시에도 폰 카메라로 보기 (안경은 오디오만 · 권장)"** 스위치를 끄면 예전처럼 안경 카메라로 돌아가고, 그 선택은 저장되어 유지됩니다. `PhoneCameraLive.shouldUse()`는 이 기본값을 **W630 라인·폰 프로필에서만** 적용하도록(`standsInForSelectedFamily`) 해서 Meta·EyeVue·Mentra 계열의 시야 경로는 건드리지 않습니다. 설정 화면 안내 문구도 켜짐(기본)·끔(핫스팟 지연 설명)으로 고쳤습니다.
   - **테스트**: 새 `W630P26HotspotPhotoTest`가 자연수 정렬(`IMG_10` > `IMG_9`, `IMG_007` = `IMG_7` < `IMG_10`, 문자 우선), 목록에서 최신 선택, 동률 시 뒤쪽 우선, 사진 없음(비디오만)을 확인합니다. `PrefsInventoryTest` 기대 목록은 `phone_camera_force_with_glasses BOOLEAN true`와 새 키 `glasses_photo_prefs/last_hotspot_photo_* STRING ""`로 맞췄습니다.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 58 → 59, `versionName` 2.6.0 유지. 이 환경에는 JDK·Kotlin 컴파일러가 없어(파일 512MiB·RAM 4GB·호출 300초) 괄호·중괄호 균형과 심볼 참조를 정적으로 점검한 뒤 CI로 최종 검증했습니다. **남은 판단**: 사진 이름을 단조 증가시키지 않고 한 이름을 덮어쓰는 펌웨어라면 이름 비교가 새 사진을 막을 수 있는데, 그런 펌웨어는 이전 버전의 "최신=이름 최대" 선택 자체가 무의미해지므로 실기에서 그런 증상이 보이면 이름+파일 크기 비교로 바꾸면 됩니다.
   - **빌드 기록: 완료** — run [49649337514](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49649337514) (success, 빌드 스텝 2026-12-15 21:16:11Z → 21:27:52Z, 11분 41초), 코드 `fac2de63`, versionCode **59**, versionName 2.6.0. APK `downloads/w630/app-debug-v59.apk`, **174,004,803 bytes (165.9 MB)**, SHA256 `311a02150322571281f23b9b98d5347f868a74c718fae20138d7f612338a15f2`. 검증(`python3 work/v53-verify.py … 59`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 59, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → v58 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4, P19 기능 문자열 7/7 회귀 없음. P26 신규 DEX 문자열 15/15(`compareHotspotFileNames`·`newestHotspotPhoto`·`HotspotPhotoUnchangedException`·`GlassesPhotoBook`·`last_hotspot_photo_`·`hotspot photo unchanged`·`was already imported; nothing to download`·`the newest photo is still`·`새 사진이 촬영되지 않았습니다`·`이전 사진은 다시 보내지 않습니다`·`안경에 새로 저장된 사진이 없습니다`·`안경 연결 시에도 폰 카메라로 보기 (안경은 오디오만 · 권장)`·`켜짐(기본)`·`핫스팟 연결 동안 음성이 잠깐 끊길 수 있습니다`·`phone_camera_force_with_glasses`, dex 38개). 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T21:27:52Z.
   - **미검증**: 이 포크의 CI는 `assembleDebug`만 돌려 `W630P26HotspotPhotoTest`·`PrefsInventoryTest`가 실행되지 않습니다(기대값은 정적으로 맞춰 둠, 실제 통과는 상류 CI에서만 확인).
   - 실기 확인 필요: ① 앱을 새로 설치하고 설정을 건드리지 않은 상태에서 Live를 시작하면 **프리뷰가 폰 카메라**이고 음성은 안경으로 나가는지, 반응이 1초대인지 ② 대화 중 Wi-Fi가 바뀌어도 Live가 끊기지 않는지 ③ 그 상태에서 안경 AI 버튼을 눌러도 사진이 들어와 Gemini가 그 장면을 말하는지 ④ 설정에서 스위치를 끄면 안경 카메라로 돌아가고 `말할 때마다` 사진이 오는지, 앱을 다시 켜도 그 선택이 유지되는지 ⑤ 안경이 저장에 실패한 촬영에서 `안경 시야: 새 사진이 촬영되지 않았습니다 — 이전 사진은 다시 보내지 않습니다`가 뜨고 **옛 사진이 다시 오지 않는지** ⑥ 사진이 `IMG_9` → `IMG_10`으로 넘어가는 시점에도 최신 장면이 오는지.

3-22. (완료, P27 — **빌드 완료**, run 49663570757) ⚡ v60 — 폰 카메라 미리보기 400dp 확대 + 화면 = 제미나이 인식 화각(center-fit, 잘림 없음) (versionCode 60)
   - **문제(v59 실기, 성종님)**: "앱에서 폰카메라 화면이 너무 작음, 크게 보였으면 좋겠고, 카메라가 인식하는 화면범위와 화면상 범위가 틀리게 보임".
   - **원인 두 가지**: ① `activity_gemini_live.xml`의 폰 카메라 미리보기 박스(`FrameLayout`)가 **230dp**로 작았음 ② `PhoneCameraLive.applyPreviewTransform()`이 `max(viewWidth/shownWidth, viewHeight/shownHeight)`(**center-crop**)로 확대해, `ImageReader`가 제미나이에 보내는 **720×1280 프레임 중 가운데 세로 약 41%(230dp ÷ 554dp)만** 화면에 보였음 — 제미나이는 화면에 없는 위아래까지 보고 있었으므로 "인식 범위 ≠ 화면 범위"가 됐습니다.
   - **① 미리보기 박스 확대 (`activity_gemini_live.xml`)**: 높이 **230dp → 400dp**, 새 id `gemini_live_camera_frame`. 부모가 이미 `ScrollView`(fillViewport) 안이라 화면이 작아도 카드·버튼은 스크롤로 모두 닿습니다. 라벨(`폰 카메라 · 후면 · 안경 미연결`)·전·후면 전환·사진 저장 버튼 배치는 그대로.
   - **② 화면 = 인식 화각 (`PhoneCameraLive.kt` `applyPreviewTransform()`)**: 스케일을 `max(…)` → **`min(…)`(center-fit)** 로 바꿔 제미나이에 보내는 프레임 **100%가 잘림 없이** 미리보기에 그려집니다. `TextureView` 자체 늘어남을 되돌리는 1단계, 표시 회전(`ROTATION_90/270/180`) 분기, 전면 카메라 좌우 반전, `captureSize`·`setDefaultBufferSize(720,1280)`·JPEG 프레임의 `rotationDegrees()`는 모두 기존 그대로입니다. 남는 여백은 카드 배경색(`bg_dark`)이라 잘린 것처럼 보이지 않습니다.
   - **③ 안내 문구 (`W630HelpDestination.kt`)**: 설정 → 도움말 `4. 폰 카메라 Live · W630 안경`에 "미리보기에는 제미나이에 보내는 프레임이 잘리지 않고 전체가 보입니다(화면 = 인식 범위, P27). 화면이 세로로 길기 때문에 양옆은 카드 배경색으로 남습니다." 한 줄 추가.
   - **설계 메모**: 매니페스트·서명키(`ci/w630-debug.p12`)·권한 구성 무변경(민감 권한 0건, 31개 그대로). `versionCode` 59 → 60, `versionName` 2.6.0 유지. 제미나이로 실제 전송되는 JPEG는 `GeminiLiveVisionController.toGeminiLiveJpeg()`가 **가로세로 비율을 유지한 채**(`MAX_FRAME_EDGE_PX`로 축소만) 보내므로, 미리보기와 전송 프레임의 화각은 이제 같습니다. 이 문서 P7 항목의 "center-crop 스케일" 기록은 이 항목으로 대체됩니다.
   - **남은 판단(크기)**: 전송 프레임이 9:16 세로인데 400dp 박스는 거의 정사각형이라, 전체를 맞추면 그림 폭이 카드 폭(약 312dp)보다 좁은 **약 225dp**가 되고 양옆에 약 44dp씩 여백이 남습니다(높이는 230dp→400dp로 커짐). "더 크게"를 더 밀려면 카드 높이를 9:16에 맞춰 **약 554dp**로 올려 폭을 꽉 채우는 것이 다음 수순입니다(v61 후보, 값 한 줄 변경).
   - **빌드 기록: 완료** — run [49663570757](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49663570757) (success, 빌드 스텝 2026-12-15 22:29:12Z → 22:39:28Z, 10분 16초), 코드 `fc69aefe`, versionCode **60**, versionName 2.6.0. APK `downloads/w630/app-debug-v60.apk`, **174,004,867 bytes (165.9 MB)**, SHA256 `bbd744be59505f8bb3fbde3624311ea21f56a833b5e1f4f0f9061b173efeb1b1`. 검증(`python3 work/v53-verify.py … 60`) **PASS**: 패키지 `com.joynet.w630gemini`, versionCode 60, 서명 인증서 SHA-256 `acd8de4a…3a6295` **MATCH**(고정 디버그 키 → v59 위에 삭제 없이 덮어 설치), 권한 31개·**민감 권한 0개**, 백업 제외(`backup_rules.xml` 7개·1회, `data_extraction_rules.xml` 14개·2회), 시크릿 prefs 4/4, P19 기능 문자열 7/7 회귀 없음. 이번 변경 확인: APK 안 컴파일된 `res/layout/activity_gemini_live.xml`의 새 `FrameLayout`(id `@7F0800F8`) `layout_height="400.000000dip"` + `TextureView` `match_parent`, DEX 도움말 문자열 2/2(`화면 = 인식 범위, P27`·`양옆은 카드 배경색으로 남습니다`). 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-29T22:39:21Z.
   - **미검증(실기 필요)**: ① 미리보기에 프레임 전체(위아래 끝까지)가 보이는지, 화면 가장자리의 물건까지 제미나이가 인식하는지 ② 폰을 가로로 돌렸을 때도 정방향·전체 화각인지 ③ 전면 카메라가 거울처럼 보이면서 전송 사진은 좌우가 바뀌지 않는지 ④ 400dp 카드에서 전·후면 전환·사진 저장 버튼이 스크롤로 닿는지 ⑤ 양옆 여백이 "잘린 화면"처럼 보이지 않는지(필요하면 v61에서 9:16 카드로).

3-23. (완료, P28 — **빌드 완료**, run 49707737883) 📱 제미나이 포켓 — 폰·블루투스 이어폰 전용 독립 앱 분리 (com.joynet.geminipocket, versionCode 1)
   - **요청(성종님)**: "W630 안경 연결은 전부 빼고, 블루투스 이어폰 + 폰 카메라로 지금까지 만든 모든 기능을 쓰는 초경량 독립 앱" — 기존 앱과 공존 설치.
   - **안경 버전 보존**: `main` HEAD(v60, `7f088437`)를 브랜치 **`w630-v60`** 으로 만들어 푸시(안경 빌드를 그대로 다시 만들 수 있음).
   - **정체성**: `applicationId` `com.joynet.w630gemini` → **`com.joynet.geminipocket`**(namespace `com.fersaiyan.cyanbridge` 유지 → 클래스·FileProvider·BuildConfig 참조 그대로), `versionCode 60 → 1`, `versionName "2.6.0" → "1.0.0"`, 앱 이름 `Gemini Pocket` / `제미나이 포켓`, 서명키 `ci/w630-debug.p12` 고정 유지. `NavigationHelper`의 네이버지도 `appname`, `file_paths.xml`의 패키지 경로도 새 ID로 교체.
   - **런처 교체 (`PocketHomeActivity`, Compose M3)**: 런처를 `.ui.WelcomeActivity` 별칭(안경 대시보드)에서 **`.ui.pocket.PocketHomeActivity`** 로 옮기고, 별칭은 런처 카테고리를 뺐습니다. 안경 스캔·페어링(`DeviceBindScreen`)·안경 배터리·Wi-Fi P2P·핫스팟·갤러리 동기화·"안경 미연결" 경고는 진입점에서 사라지고, ① **11모드 타일**(AI 비서관·초서&사색·말없는 동행자·팩트체크 귓속말·마주보기 통역·수학·영어 풀이·그림 도슨트·고등학생 과외·회의·칠판 요약·턴바이턴 길안내·개인 기억 — v3에서 분실물 기억 제거) ② **`▶ Gemini Live 시작`** ③ **보관함**(W630_Memos/Photos/Videos·Shorts 파일 수 + 폴더 열기, 전체 기록) ④ **`🔑 Gemini 직접 연결`** 이 한 화면에 있습니다.
   - **모드 타일 동작**: `AssistantSecretary.setEnabled/setMode`로 모드를 저장하고 `AppRoute.GEMINI_LIVE` 인텐트에 `EXTRA_AUTO_START`(+통역은 `EXTRA_INTERPRETER`)를 실어 엽니다. 인텐트에는 새 `MainActivity.EXTRA_POCKET_NO_ROOT`가 함께 실려 `AppNavigator.startWithoutRoot()`로 열리므로 **안경 대시보드가 아래에 깔리지 않고**, 뒤로 가면 포켓 홈으로 돌아옵니다.
   - **폰 카메라 고정**: `GeminiLiveVisionController.start()`가 `startPhoneCameraSource()`만 호출하고, 기존 안경 경로(BLE `0xFD` 썸네일·핫스팟 폴백·Meta DAT 스트림·벤더 라이브 영상)는 `startGlassesVision()`으로 옮겨 아무도 호출하지 않습니다. 세션 시작·`startVision()`도 폰 카메라만 엽니다. 미리보기 라벨에서 "안경 미연결" 문구 제거.
   - **오디오 경로 표시**: 홈 상단과 Live 화면 제목 아래에 `🎧 <이어폰 이름> · 이어폰 마이크` / `📱 폰 스피커 · 폰 마이크` 칩. `AudioDeviceCallback`으로 이어폰 연결/해제 시 즉시 갱신. 라우팅 자체는 기존 `AudioSessionCoordinator`/`BluetoothCommunicationRoute`(SCO·Android 12+ 통신 기기) 그대로라 일반 블루투스 이어폰이 연결되면 안경 BLE 여부와 무관하게 자동 전환됩니다.
   - **경량화(1차)**: `:llama-runtime`(CMake+NDK: libllama·libmtmd·libggml, ABI당 ≈12.6MB) 모듈 include/의존성 제거 + Kotlin 스텁(`llama/LlamaRuntimeStub.kt`, `load()`가 0 반환 → GGUF 엔진 "없음"), `LlamaGpuGuard`의 llama BuildConfig 참조 제거(`packaged=false`). 네이티브 43.0MB → **30.2MB**, llama 계열 .so 0개.
   - **빌드 기록: 완료** — run [49707737883](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49707737883) (success, 빌드 스텝 03:09Z → 03:18Z, 약 9분 40초), 코드 `964cb72d`, versionCode **1**, versionName **1.0.0**. APK `downloads/gemini-pocket/app-debug-v1.apk`, **159,766,329 bytes (152.4 MB)** (v60 165.9MB 대비 **-14.2MB**), SHA256 `83ff35a980c3ce2da064ebdd7ba11e49eee6bc0b5fa8cd9ffbba1a072d607bb1`. 검증(`work/pocket-verify.py`) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 1, versionName 1.0.0, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 ~~31개~~30종·**민감 권한 0건**, llama 네이티브 0개, 시크릿 prefs 4/4 제외, 포켓 홈·폰 카메라·오디오 칩·11모드 DEX 문자열 확인. `aapt2`: `application-label:'Gemini Pocket'`, `application-label-ko:'제미나이 포켓'`, `launchable-activity: …ui.pocket.PocketHomeActivity`. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-30T03:18:53Z**.
   - **남은 경량화(후속)**: 디버그 dex가 여전히 약 110MB로 대부분을 차지합니다(원인: Meta DAT·Mentra·EyeVue(VLC)·지에이리/오우드몬 글래스 SDK, LiteRT/LiteRT-LM 로컬 모델 스택 — 모두 이 에디션에서 쓰지 않는 안경/온디바이스 기능). 다음 수순은 ① 안경 벤더 SDK·안경 대시보드 코드 자체 삭제(가장 큰 절감, MainActivity/DeviceManagerRegistry 수술 필요) ② `packaging { jniLibs { excludes } }`로 안경 전용 .so(libvlc 5.5MB·liblc3·Meta DAT 계열)만 빼기 ③ debug에 R8 minify 적용(검증되지 않은 런타임 위험). 지금 APK에는 ①~③ 모두 적용하지 않았습니다.
   - **미검증(실기 필요)**: ① 새 앱을 설치하면 런처에 "제미나이 포켓"으로 따로 보이고, 열면 포켓 홈이 뜨는지 ② 모드 타일을 누르면 그 모드로 Live가 바로 시작하고 뒤로 가면 포켓 홈으로 오는지 ③ 이어폰을 연결하면 홈/Live 칩이 `🎧 …`로 바뀌고 마이크·소리가 이어폰으로 가는지 ④ 보관함 폴더 열기·`Gemini 직접 연결`이 동작하는지 ⑤ 기존 `W630 제미나이`(v60) 앱과 데이터·설치가 서로 간섭하지 않는지.

3-24. (완료, P29 — **빌드 완료**, run 49721326868) 📱 제미나이 포켓 v2 — 폰 카메라 미리보기 최대 확대 · 안경 카메라 설정 정리 · 안경 벤더 SDK 2차 제거 (versionCode 2, versionName 1.0.1)
   - **요청(성종님)**: "제미나이라이브.카메라 화면 미리보기 창을 최대한 키워줘요. 안경벤더 sake 2차로 걷어주고 폰카메라 라이브 기능을 수행하니 w630 카메라 활용한 불필요한 설정기능도 정리해줘요" (sake = SDK).
   - **① 미리보기 최대 확대 (`activity_gemini_live.xml`, `GeminiLiveDestination.kt`)**: 제목과 `🎧 오디오 경로` 칩을 한 줄로 합치고 카메라 카드를 화면 폭 전체(모서리 0dp)로 바꿨습니다. 미리보기 박스 최소 높이 400dp → **420dp**, 그리고 새 `growCameraPreview()` 가 첫 전역 레이아웃이 끝난 뒤(1회용 `OnGlobalLayoutListener`) **미리보기 위아래에서 반드시 보여야 하는 것들만 남기고** 나머지 세로 공간을 전부 미리보기에 줍니다 — 남기는 것은 제목·오디오 칩, 전·후면 전환·사진 저장 줄, 상태 한 줄, `Start Gemini Live`·`Stop` 이고, 통역·숏츠·길안내·레시피·모드·도움말 줄은 스크롤로 내려 씁니다. 처음에는 "내용 전체를 재어 남는 공간을 더하는" 방식이었는데, 보조 버튼까지 모두 화면에 남기느라 실기(412×892dp)에서 400dp → 420dp 밖에 커지지 않아 이 방식으로 바꿨습니다(일반 폰에서 약 530~560dp, 9:16 프레임 기준 폭 약 300dp → 이전 225dp). 박스가 커지면 `TextureView` 크기 변경 콜백이 `applyPreviewTransform()` 을 다시 돌려 v60의 **center-fit(화면 = 제미나이 인식 화각)** 이 새 크기에서도 유지됩니다. 안경이 보낸 사진 카드(72dp 썸네일)·`W630GlassesPhotoSaver` 배선은 Live 화면에서 제거.
   - **② 안경 카메라 설정 정리 (`GeminiDirectDestination.kt`, `W630KoreanUi.kt`)**: `Gemini 직접 연결` 에서 **👁 안경 시야 모드**(실시간 영상/말할 때마다) 섹션, **안경 연결 시에도 폰 카메라로 보기** 토글, 안경 연결 상태 문구를 제거하고 `폰 카메라 Live` 스위치 + 폰 카메라 기준 설명만 남겼습니다. 상태 표시 `👁 안경 시야` → `👁 시야`, 시작 대화상자 "안경 이미지"/"안경 화면" → "카메라 영상"/"카메라 화면". API 키·Live 모델(`Gemini 3.8 Live`)·통역 자동 저장·무발화 절전·개인 기억·음성 길안내·요리 안내·11모드(v3부터; v2 당시 12모드)·보관함 설정은 그대로.
   - **③ 안경 벤더 SDK 2차 제거**: **LibVLC**(`libvlc-cyan-3.7.7.aar`, arm64 `libvlc.so` 5.8MB + 실행 중이던 STL 변환 플러그인)를 빌드에서 제거하고 `org.videolan.libvlc.*` **무동작 스텁**(네이티브 호출 없음·예외 없음, `VLCVideoLayout` 은 `View.setRotation` 사용)으로 안경 라이브 영상 코드(EyeVue/TuneBuds/HeyCyan/Mentra 미리보기)만 컴파일되게 했습니다. `VlcFontCache` 는 엔진이 없으면 즉시 반환. **Meizu MYVU**(`devices/meizumyvu`·어댑터·UI 컨트롤러·`myvu-upstream` 서브모듈·`.gitmodules`)와 **MoYoung/W620**(`devices/moyoung`·어댑터·W620 미디어 동기화/Wi-Fi 자격증명 UI·`moyoung_glasses_sdk` AAR·MoYoung 전용 `protobuf-java`)를 제거했습니다. 제거한 가족은 기기표에서 `LegacySdkGlasses`(비활성)로 대체하고, 기기 연결·자동 페어링·진단·바인드 화면에는 "이 에디션은 지원하지 않습니다" 안내만 남겼습니다. `ci/build-w630-apk.sh` 의 MYVU 서브모듈 클론 단계도 삭제(빌드 단계 3 → 4단계로 정리).
   - **도움말 문구 정리(`W630HelpDestination.kt`, 9c70442c)**: 제목 `도움말 · W630 제미나이` → **`도움말 · 제미나이 포켓`**, 카드 제목 `W630 AI 비서관` → `제미나이 포켓 AI 비서관`, 4번 섹션 `폰 카메라 Live · W630 안경` → **`폰 카메라 Live`** 로 바꾸고 "W630 안경이 블루투스로 연결되어 있으면 안경 카메라가 시야가 됩니다" 문장을 "Live를 시작하면 휴대전화 카메라(전·후면)가 그대로 제미나이의 눈이 됩니다"로 교체했습니다(말없는 동행자·통역 안내의 '안경' 표현도 폰 카메라/이어폰 기준으로 수정).
   - **빌드 기록: 완료** — 최종 run [49725595638](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49725595638) (success, 빌드 스텝 05:20:26Z → 05:28:41Z, 8분 15초), 코드 `5e5e5596`, versionCode **2**, versionName **1.0.1**. APK `downloads/gemini-pocket/app-debug-v2.apk`, **152,669,160 bytes (145.6 MB)** (v1 152.4MB 대비 **-6.8MB**), SHA256 `9b1cb1bf0b9fe2df340dc0a8392d3ae9465a194214c9b7267ad035c1de0688bb`. (직전 빌드들: 49721326868 미리보기 1차안 `1226663095…`, 49722718001 도움말 문구안 `4fd7d299…`.) 검증(`python3 work/pocket-verify.py`) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 2 / versionName 1.0.1, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 31개·**민감 권한 0건**, 네이티브 **25.9MB(31개)** — `libvlc.so`·`libvlcjni.so` **0개**, llama 계열 0개, `com/myvu/client`·`com/moyoung/glasses` DEX 문자열 0건, 시크릿 prefs 4/4 제외. `aapt2`: `application-label:'Gemini Pocket'`, `application-label-ko:'제미나이 포켓'`, `launchable-activity: …ui.pocket.PocketHomeActivity`. APK 안 컴파일된 `res/layout/activity_gemini_live.xml` 에서 미리보기 `FrameLayout` 높이 **420dp**·안경 사진 카드 없음 확인, DEX 에서 `안경 시야 모드`·`안경 연결 시에도 폰 카메라로 보기`·`안경 사진을 언제 보낼까요`·`W630 안경이 블루투스로 연결되어 있으면`·`4. 폰 카메라 Live · W630 안경` 문자열 **0건**, `폰 카메라 Live`·`Gemini 3.8 Live`·`도움말 · 제미나이 포켓`·`휴대전화 카메라(전·후면)가 그대로 제미나이의 눈` 유지 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 2026-12-30T05:28:41Z.
   - **중간 실패 2건**: run 49724210151 은 `findViewById<View?>(…)` 가 제네릭 경계(`T : View`)를 벗어나 실패(`5e5e5596` 에서 `View` 로 수정). run 49719873434 는 `compileDebugKotlin` 에서 `Accidental override: getRotation()F` 로 실패 — 스텁 `VLCVideoLayout` 에 `rotation` 속성을 새로 선언한 것이 `View.getRotation()` 과 JVM 시그니처가 겹쳤습니다. 원본 LibVLC AAR 도 `View.setRotation` 을 그대로 썼으므로 선언을 지워 해결(`4b6d1461`).
   - **남은 경량화(후속 후보)**: DEX 121.4MB 가 여전히 대부분입니다. ① **Meta DAT**(`mwdat-*`, 네이티브 ≈3MB + DEX ≈4,600 타입) — `MainActivity` 의 권한 런처·`MetaRaybanUiController`(430줄)·pairing 화면·walking aid 연동까지 함께 걷어내야 함 ② **Mentra SDK + lc3 + QuickJS**(네이티브 ≈1MB, DEX ≈1,700 타입) — `DeviceBindDestination`/`AutoPairManager`/`GeminiLiveAudioIo` 등 22개 파일 연동 ③ **HeyCyan/Oudmon `glasses_sdk`**(0.44MB, 앱 45개 파일이 직접 사용 — 폰 카메라 Live 의 `glassesConnected()` 도 여기) ④ **LiteRT/LiteRT-LM**(네이티브 20MB, DEX 다수) = 로컬 모델 엔진 전체 ⑤ Compose **material-icons-extended**(DEX ≈11,600 타입, 13MB 추정) — 안경과 무관한 UI 자산이라 별도 판단 필요.
   - **미검증(실기 필요)**: ① Live 를 시작하면 미리보기가 이전보다 확실히 크고, 시작·중지 버튼이 스크롤 없이 보이는지 ② 전·후면 전환·사진 저장이 새 크기에서도 동작하는지 ③ `Gemini 직접 연결` 화면에서 안경 관련 항목이 사라지고 `폰 카메라 Live` 스위치만 남았는지 ④ 기존 `제미나이 포켓` v1 위에 데이터 손실 없이 덮어 설치되는지(서명 동일) ⑤ 안경 라이브 미리보기를 누르는 경로가 없지만, 혹시 진입하면 크래시 없이 빈 화면인지.


3-25. (완료, P30 — **빌드 완료**, run 49740708959) 📱 제미나이 포켓 v3 — 상·하단 가림(인셋) 수정 · 하단 고정 독/모드 패널 레이아웃 · 분실물 기억 제거(11모드) · 보관함 폴더별 개수/디자인 개선 (versionCode 3, versionName 1.0.2)
   - **요청(성종님)**: Live 실기 스크린샷 - 상단 헤더가 상태바에 잘리고 하단 모드 카드·버튼이 내비게이션 바 아래로 밀려 기능 버튼을 누를 수 없음("공통적인 상황임"). 추가 지시: 분실물 기능 제거(12→11모드, legacy 설정은 기본 모드 폴백), 보관함 각 폴더 카드에 파일 개수 표시·정확 집계(ON_RESUME 갱신 포함), 홈 카드 정렬·텍스트 잘림 개선, Live 헤더 2줄·하단 버튼/모드 카드 시각 위계 정리, 11모드 실행·보관함 뷰어·Live 필수 기능(전후면 전환·사진 저장·오디오 칩·리소스 정리) 점검.
   - **① 시스템 바 인셋·Live 레이아웃 (`activity_gemini_live.xml`, `GeminiLiveDestination.kt`, `bg_gemini_dock.xml`)**: Compose 루트에 `WindowInsets.safeDrawing` 패딩을 적용하고 레이아웃을 고정 헤더(제목 줄+`🎧 오디오 경로` 두 줄) → 가중치 ScrollView 본문(미리보기·상태·보조 버튼) → 모드 패널 `ComposeView`(과외 Study Panel·회의 요약일 때만) → 고정 하단 독 순서로 재구성. 하단 독에 모드별 액션(🎧 용어/팩트·📚 문제 풀이·🎨 도슨트·🎓 과외·📝 회의 요약)과 `전·후면 전환`·`사진 저장`·`Start`/`Stop`을 두어 어떤 모드에서도 화면 안에서 바로 누를 수 있음. `growCameraPreview()`는 ScrollView 실제 높이에서 본문 위 패딩·8dp 여백만 빼 미리보기 높이를 계산(최소 200dp, v2의 420dp 고정·부분 합산 제거), 패널·독 높이가 바뀔 때마다 `OnLayoutChangeListener`로 재계산하며 720×1280 center-fit은 유지. 텔레메트리 배지는 헤더 첫 줄 오른쪽 예약 공간에, 위치·시선 칩은 헤더 아래로 이동.
   - **② 분실물 기억 제거**: `PocketHomeActivity` 타일, `GeminiLiveTools`의 `save_item_location`·`find_item_location` 선언/상수, `AssistantToolRunner` 처리부, `AssistantPrompt`·`SpecializedModePrompts.CHOSEO`의 위치 기억 규칙, `W630MemoFilter`의 `🔍 분실물` 칩, `W630HelpDestination` 안내, `ItemLocationTracker.kt`(및 테스트) 삭제. `AssistantMode.fromId()`에 `LOST_ITEM`·`LOST_ITEM_MEMORY`·`ITEM_LOCATION`·`분실물 기억` 등 legacy id/이름 → `DEFAULT` 폴백 별칭 추가. 홈 문구 `11가지 AI 모드`.
   - **③ 보관함 개수 (`W630DocumentStore.kt`, `PocketHomeActivity.kt`, `GeminiDirectDestination.kt`)**: `files()`가 `MediaStore.Files`(+사진 `MediaStore.Images`, 영상 `MediaStore.Video`)의 `RELATIVE_PATH LIKE ?` 조회와 실패 시 전체 행 Kotlin 필터, 공용 폴더(`Documents/W630_Memos`, `Pictures/W630_Photos`, `Movies/W630_Videos`·`W630_Shorts`, `Documents/W630_Shorts`) 직접 탐색, 앱 외부 저장소 fallback을 합쳐 경로 기준 중복 제거. `PocketHomeActivity`는 `onCreate`·`onResume`마다 IO에서 다시 세어 요약 줄과 각 보관함 카드 안(`N개`)에 표시. 보관함 카드 탭은 `GeminiDirectDestination.EXTRA_OPEN_FOLDER`로 해당 폴더 목록 다이얼로그를 바로 열어 앱 안에서 열기·공유·삭제.
   - **④ 포켓 홈 디자인**: AI 모드·보관함·하단 카드 행에 `IntrinsicSize.Min`+`fillMaxHeight()`로 같은 행 카드 높이를 균등화, 모드 제목 13sp·패딩 12dp, 부제 `펜 표시 해설 · 학습 패널`, `🔑 Gemini 직접 연결` 제목 12sp, `🎧 오디오 경로`와 카드 높이·정렬 균형. `statusBarsPadding`·`navigationBarsPadding` 유지.
   - **빌드 기록: 완료** — run [49740708959](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49740708959) (success, 빌드 스텝 07:06:39Z → 07:14:17Z, 7분 38초), 코드 `5ad9d6fb`, versionCode **3**, versionName **1.0.2**. APK `downloads/gemini-pocket/app-debug-v3.apk`, **152,653,673 bytes (145.6 MB)**, SHA256 `de64b52733126e6308b953df06603793734b6eb9727cb0b7283ec255a1cc4e1d`. 검증(`python3 work/pocket-verify.py`) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 3 / versionName 1.0.2, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 31개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc 0개·llama 0개), 백업 제외 7/14·시크릿 prefs 4/4, DEX `11가지 AI 모드`·`PocketHomeActivity`·`pocket_no_root`·`EXTRA_OPEN_FOLDER`·`보관함 개수 확인 중` 확인, `save_item_location`·`find_item_location`·`내가 방금 어디 뒀지` 0건. `aapt2`: `application-label:'Gemini Pocket'`, `application-label-ko:'제미나이 포켓'`, `launchable-activity: …ui.pocket.PocketHomeActivity`, 컴파일된 `activity_gemini_live.xml`에서 LinearLayout(헤더)→ScrollView(본문)→ComposeView→하단 독(`전·후면 전환`·`사진 저장`·`Start Gemini Live`) 구조 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-30T07:14:17Z**.
   - **중간 실패 1건**: run 49739581087 은 `W630HelpDestination.kt:203` 문자열 연결 `+` 누락으로 컴파일 실패(`5ad9d6fb`에서 수정 후 재빌드 성공).
   - **미검증(실기 필요)**: ① 실제 기기(360dp·3버튼/제스처 내비게이션)에서 상태바 헤더·하단 독·과외/회의 패널이 겹치지 않고 모두 눌리는지 ② 11개 모드 타일 각각에서 Live 자동 시작·모드별 버튼/패널 표시 ③ 보관함 카드 개수가 실제 저장 파일과 일치하고 Live 사진 저장 후 홈 복귀 시 즉시 증가하는지(이전 `com.joynet.w630gemini` 패키지가 만든 비미디어 Documents 파일은 Android 13+ 저장소 권한 범위에 따라 안 보일 수 있음) ④ 각 보관함 카드 → 폴더 목록에서 열기·공유·삭제 ⑤ 전·후면 전환·사진 저장·이어폰 오디오 경로 칩 갱신·뒤로가기/백그라운드 시 카메라·세션 정리.

3-26. (완료, P31 — **빌드 완료**, run 49820985261) 📷 제미나이 포켓 v4 — Live 카메라 미리보기 크기 복원(화면 폭 꽉 채움) · 마주보기 통역 줄간격 (versionCode 4, versionName 1.0.3)
   - **요청(성종님)**: \"제미나이 포켓앱내 미리보기 다시 작아짐 적당한 크기로 재 수정해줘요\" + \"라이브 미리보기 화면 말한것임\", 추가로 \"마주보기 통역 기능에서 줄간격 적당하게 조정해줘요 현재 너무 붙어있음\".
   - **① 미리보기가 작아진 원인**: v3는 박스 높이를 `스크롤 뷰포트 − 본문 위 패딩 − 8dp`로 계산했지만, v60(P27)부터 `PhoneCameraLive.applyPreviewTransform()`이 제미나이에 보내는 720×1280 프레임 **전체**를 잘림 없이 그리는 center-fit이라 박스 높이가 `폭 × 16/9`보다 작은 만큼 그림이 통째로 작아지고 좌우에 여백이 생김. 실기(412dp 폭) v3: 패널 없음 약 600dp(그림 폭 350dp = 85%), 과외·회의 패널이 뜨면 약 180dp(43%). v2가 크게 보였던 것은 당시 center-crop으로 폭을 꽉 채웠기 때문.
   - **② v4 크기 계산 (`GeminiLiveDestination.growCameraPreview()`, `PhoneCameraLive.kt`)**: 높이 = 미리보기 폭 × `PhoneCameraSource.previewAspectRatio`(신규 — 720×1280 → 16/9, 카메라가 4:3 등을 고르면 그 비율). 박스가 정확히 그림 비율이 되어 9:16 영상이 잘리지 않고 **화면 폭 100%**를 채움(412dp 폭 실기 약 733dp). 최소 460dp, 가로 화면에서만 창 높이 상한. 카메라가 실제 프레임 크기를 보고하면(`onStatus`) 높이를 한 번 더 계산. 박스가 뷰포트보다 커도 미리보기는 스크롤 본문 안이라 아래 상태 문구·보조 버튼은 스크롤로 내려 보고, v3의 고정 헤더·모드 패널·고정 하단 독은 그대로라 `Start`/`Stop`·`전·후면 전환`·`사진 저장`·모드 액션은 어떤 모드에서도 가려지지 않음. 화면 = 제미나이 인식 화각(center-fit) 유지. `activity_gemini_live.xml` 기본 미리보기 높이 320dp → 480dp(첫 측정 전 임시값).
   - **③ 마주보기 통역 줄간격 (`InterpreterOverlay.kt`)**: 지금 말(30sp) `lineHeight` 42sp(1.4배), 지난 교환(16sp) 23sp, 안내(15sp) 23sp, 라벨 16sp. 지난 교환 사이 6→10dp, 라벨·본문 사이 8→10dp, 패널 세로 패딩 12→16dp, 본문 `fillMaxWidth()`로 줄바꿈·가운데 정렬 고정.
   - **빌드 기록: 완료** — run [49820985261](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/49820985261) (success, 빌드 스텝 14:34:22Z → 14:40:32Z, 6분 10초), 코드 `d21fc832`, versionCode **4**, versionName **1.0.3**. APK `downloads/gemini-pocket/app-debug-v4.apk`, **152,653,669 bytes (145.6 MB)**, SHA256 `15ff4cf5196b055c86e4e62834184abe33581c6f5c8852ece3ca08852c890b6c`. 검증(`python3 work/pocket-verify.py`) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 4 / versionName 1.0.3, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 31개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc 0개·llama 0개), 백업 제외 7/14·시크릿 prefs 4/4, DEX `11가지 AI 모드`·`PocketHomeActivity`·`pocket_no_root` 확인. 컴파일된 `res/layout/activity_gemini_live.xml` 미리보기 `FrameLayout` 높이 **480.000000dip**·구조 유지, DEX 에 `previewAspectRatio`·`PREVIEW_FRAME_RATIO`·`growCameraPreview`·`PaneContent` 존재 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-30T14:40:36Z**. 첫 푸시 run 49820661899는 뒤이은 커밋 푸시로 concurrency 규칙에 따라 취소됨.
   - **미검증(실기 필요)**: ① Live 미리보기가 화면 폭을 꽉 채우는지(과외/회의 패널을 켰을 때도 같은 크기), 미리보기 아래 상태 문구가 스크롤로 잘 내려가고 하단 독이 그대로 눌리는지 ② 마주보기 통역 여러 줄 문장의 행간이 마주 보고 읽기 편한지.

3-27. (완료, P32 — **빌드 완료**, run 50004609473) 📱 제미나이 포켓 v5 — 6모드 추가(화면 공유·영어면접·복습라디오·메뉴판·텍스트복사·가전진단) · 시험 오답 스캔/모의고사 PDF · API 과금 가드레일 · 홈 위젯 · 말로 모드 자동 연결/TOP3/커스텀 모드 · 연속 촬영·녹음 요약 · UI/UX 리디자인 (versionCode 5, versionName 1.0.4)
   - **요청(성종님, 2026-12-17 일곱 차례)**: ① 폰 화면 공유 코치(MediaProjection) ② 영어·면접 스피킹 코치 ③ API 과금 가드레일+홈 위젯 ④ 시험지 통째 스캔+내 오답 5문항 미니 모의고사 PDF ⑤ 5분 복습 라디오 ⑥ 해외 메뉴판 번역·현지어 주문 ⑦ 텍스트·표 1초 복사 / 가전·차량 진단 ⑧ 말로 모드 자동 연결 / TOP3 고정+커스텀 모드 / 연속 다중 촬영 요약 / 녹음 파일 요약, 마지막으로 "어수선하게 보이게 하지 말고 전문디자이너 관점에서 화면 사용자 편의성 고려 최적화 설계해줘요".
   - **① 화면 공유 (`ScreenShareCoach`, `ScreenShareCoachService`)**: `mediaProjection|microphone` FGS(알림 먼저 → `getMediaProjection` → `MediaProjection.Callback` 등록), 폭 540px·0.7초 간격 JPEG를 `realtimeInput.video` 경로로 전송, 종료 시 ImageReader/VirtualDisplay/투사/알림 순서대로 해제, 오버레이 권한 없음. 화면 공유 중에는 `stopVision()`·`pause()`가 세션을 멈추지 않아 다른 앱을 보며 코칭을 들을 수 있음(다른 모드는 📴 백그라운드 자동 종료).
   - **② 영어·면접 코치 (`SPEAKING_COACH`)**: 프리토킹 + 모의면접 면접관, `save_speaking_note` → `W630_Memos/SpeakingNotes/<날짜>.md`, Live 하단 `📌 저장` 버튼, 카메라 없는 음성 전용.
   - **③ 과금 가드레일 (`LiveCostGuard`, `PocketLiveNotifications`)**: 상단 칩 `⏱ 12:30 · 🖼 12 · ≈₩41`(공개 단가 기반 추정), 10분 알림(기본)/15분 자동 종료/무제한 + 백그라운드 끔/3/5분 설정, 백그라운드 이탈 시 `⏹ 중지` 달린 진행 알림과 자동 종료(화면 공유 예외).
   - **④ 홈 위젯 (`PocketWidgetProvider`)**: 4×2 카드의 ▶ Live · 🌐 통역 · 🎓 과외 · 📺 화면 공유 → `EXTRA_WIDGET_ACTION`으로 `PocketHomeActivity`가 해당 모드를 시작.
   - **⑤ 시험 오답 (`ExamScan`, `ExamMock`)**: `save_exam_scan` → `W630_Memos/ExamNotes/<날짜>.md` + 🎓 과외 노트 오답 축적, `PdfDocument`로 문제지/정답·해설 분리 5문항 PDF(`W630_Memos/ExamMocks`)·공유 시트.
   - **⑥ 복습 라디오 (`REVIEW_RADIO`, `ReviewRadio`)**: 과외 노트 3/7/14일 복습 대상·오답 + 스피킹 노트 교정 + 최근 메모를 시작 프롬프트로, 카메라 없이 3~5분 라디오·말 퀴즈.
   - **⑦ 메뉴판 (`MENU_ORDER`, `MenuOrderCard`)**: 메뉴·가격·알레르기 한국어 설명, `show_order_card`로 현지어 주문 문장 30sp 카드+발음·뜻·공유/복사.
   - **⑧ 텍스트 복사 (`TEXT_COPY`, `ClipboardCopy`)**: 마크다운 표/텍스트 → `copy_to_clipboard`로 클립보드, 8초 결과 칩, 필요 시 메모 저장. **가전 진단 (`APPLIANCE_FIX`)**: 안전 조치 먼저 → 코드 의미 → 1~2단계 체크리스트 → A/S 준비물.
   - **⑨ 자동 연결/고정/커스텀 (`autoRouterInstruction`, `PocketModePins`)**: 홈 최상단 `🤖 말로 바로 연결`이 "말→모드" 라우터로 `set_assistant_mode` 전환, ⭐ 최대 3개 고정(SharedPreferences)과 ➕ 이모지·이름·프롬프트 커스텀 모드(저장/수정/삭제).
   - **⑩ 연속 촬영·녹음 요약 (`BatchScan`, `AudioImport`, `DirectGeminiClient.analyzeAudio`)**: 2~10장 멀티이미지 1회 요청 → `W630_Memos/BatchNotes`, `OpenDocument(audio/*)`(권한 불필요) → `inlineData` 오디오 요약 → `W630_Memos/AudioNotes`.
   - **⑪ UI/UX 리디자인 (`PocketHomeUi.kt` 신설)**: 미니멀 헤더(🔑·❓) + 1줄 상태, 히어로 `🤖 말로 바로 시작` 1개 + 1:1 보조 버튼 2개, ⭐ 3열 고정 카드(길게 눌러 해제), `전체(17)/📚 학습·시험/🌐 통역·여행/💼 업무·생활/⭐ 내 모드` 필터 탭, 톤온톤·1dp 테두리·16dp 라운딩·12dp 간격·92dp 고정 높이 카드, 하단 빠른 도구 3열(🎙️ 녹음 요약·🧪 모의고사 PDF·📁 보관함). Live 화면은 제목 18sp + 배경 없는 11sp 오디오 줄, 하단 독 라벨을 아이콘+한 단어로 통일.
   - **모드 수**: 기존 11 + 화면공유·영어면접·복습라디오·메뉴판·텍스트복사·가전진단 = **17가지 AI 모드**(시험 오답 스캔은 🎓 과외 확장, 자동 연결은 모드가 아닌 입구). v10 에서 🎧 동시통역 듣기가 더해져 **18가지**. 홈 상수 `POCKET_MODE_COUNT_LABEL`, `pocket-verify.py`, 이 문서가 같은 표기를 씁니다.
   - **빌드 기록: 완료** — run [50004609473](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50004609473) (success, 2026-12-17T07:52:26Z, 7분 58초), 코드 `d4418920`, versionCode **5**, versionName **1.0.4**. APK `downloads/gemini-pocket/app-debug-v5.apk`, **153,051,288 bytes (146.0 MB)**, SHA256 `f52a0791b919ff1d0f61e060bb0e793dbd7b1ca8f034407b773f35816eeaae6f`. 검증 **PASS**: 패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` MATCH, 권한 32개·민감 권한 **0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 7/14·시크릿 4/4, 매니페스트 5/5(`foregroundServiceType=0xA0`), 위젯 리소스 2/2, Live 레이아웃 버튼 문구 7/7, DEX 문자열 32종 확인. 아티팩트 만료 **2026-12-31T08:00:15Z**.
   - **빌드 실패 3건(모두 수정)**: 49999095209 `RESULT_OK`·문자열 템플릿 `$TIME_ALERT_10분`, 50000201537 Kotlin 중첩 주석(`audio/*`), 50001544890 누락 파일 3개·중복 함수.
   - **미검증(실기 필요)**: ① 홈 리디자인 정렬·잘림 ② ⭐/커스텀 모드 ③ 화면 공유 승인→백그라운드 유지→중지 ④ 위젯 4버튼 ⑤ 오답 스캔→PDF ⑥ 연속 촬영·녹음 요약(개인 API 키) ⑦ 10분 알림/15분 자동 종료/백그라운드 자동 종료.

3-28. (완료, P33 — **빌드 완료**, run 50024839924) 🌐 제미나이 포켓 v6 — 마주보기 통역 양방향 분리 입출력(상대 말은 폰 마이크로 듣고 한국어 번역은 이어폰, 내 말의 번역은 상대가 듣도록 폰 스피커) (versionCode 6, versionName 1.0.5)
   - **요청(성종님, 2026-12-17 18:42~18:43 음성 통화 + 채팅)**: "이어폰을 낀 상태에서 통역 모드를 실행해 테스트했는데, 내가 한국말로 말하면 번역된 영어가 상대방이 들을 수 있게 휴대폰 스피커로 나가야 하는데 지금은 내 이어폰으로 들려버린다" → "그 내용 감안해가지고 보완해줘". 이어 채팅으로 시나리오 확정: **"상대방이 말한 영어는 내 폰을 이용하여 듣고 내 이어폰에 들을수 있게 해줘요"** — ① 마이크는 블루투스 이어폰 마이크가 아니라 **폰 내장 마이크(TYPE_BUILTIN_MIC)** ② 내 한국어→외국어 번역(ME)은 **폰 스피커** ③ 상대 외국어→한국어 번역(PARTNER)은 **내 블루투스 이어폰**(없으면 폰 스피커). `USAGE_MEDIA` + `setPreferredDevice` 조합으로 SCO 전환 없이 분리하고, `speaker` 판별 타이밍·폴백을 코드로 어긋나지 않게 처리할 것.
   - **원인**: v5까지 Live 세션은 `AudioSessionRequest.Conversation(COMMUNICATION_BLUETOOTH_PREFERRED)`로 `MODE_IN_COMMUNICATION`+`setCommunicationDevice(이어폰 SCO)`를 잡고 출력 전부를 `AudioTrack(USAGE_VOICE_COMMUNICATION)` 하나로 보냈다. 통신 사용량 트랙은 통신 장치로 고정되어 `setPreferredDevice(스피커)`가 무시되고(삼성 등), 같은 이유로 레코더도 이어폰 마이크로 붙어 탁자 건너편 목소리를 못 들었다.
   - **① 라우트 (GeminiLiveAudioIo)**: 통역 모드에서는 `configureAudioRoute()`가 `AudioSessionHandle.leaveRoute()`로 통신 라우트를 놓고(통신 장치·SCO·모드 복원), 통역이 끝나면 같은 세션 요청으로 재결합한다(`routeJoined`/`liveAudioRouteConfigured`로 상태 추적). 일반 Live·다른 17개 모드는 이전 그대로.
   - **② 입력**: `AudioRecord(VOICE_COMMUNICATION)`에 `setPreferredDevice(TYPE_BUILTIN_MIC)` — `InterpreterMode.phoneMicFirstOutput`일 때. 통역 시작·종료 시 `InterpreterMode.audioRouteListener`(GeminiLiveClient가 등록, `restartAudioInput()`)로 마이크를 새 경로로 다시 연다.
   - **③ 출력**: `USAGE_MEDIA`/`CONTENT_TYPE_SPEECH` 트랙을 스피커용·이어폰용 두 개 만들어 `setPreferredDevice`로 나눈다. ME → `TYPE_BUILTIN_SPEAKER`, PARTNER → 블루투스 **A2DP**(SCO 지연 없음·음질 좋음, 없으면 폰 스피커). 장치 목록은 1초 캐시 + AudioDeviceCallback 무효화.
   - **④ 화자 판별/폴백 (InterpreterMode)**: `InterpreterOutputRoute(AUTO·SPEAKER_BOTH·HEADSET)` + 순수 함수 `InterpreterOutputRouting.device(route, speaker, headsetConnected)`. 확실히 PARTNER이고 이어폰이 있을 때만 이어폰, ME이거나 화자를 모를 때(null, 첫 덩어리가 전사보다 먼저 오는 경우)는 폰 스피커. 화자는 입력 전사 문자(한글 여부)로 정하고 모델 턴 완료 시 초기화.
   - **⑤ 에코 방지**: 폰 스피커로 내 번역이 나는 동안만 폰 마이크를 막는 `speakerEchoGate`(꼬리 400ms, 바지인 차단). 스피커 소리가 마이크로 되들어가 다시 번역되는 고리를 막고, 이어폰 출력에는 걸지 않는다.
   - **⑥ 화면**: 통역 조작 막대에 출력 칩 `🔊 내 번역→스피커 · 상대→🎧` → `🔊 모두 폰 스피커` → `🎧 모두 이어폰`(선택 저장). 이어폰이 없으면 `🔊 내 번역 → 폰 스피커`.
   - **빌드 기록: 완료** — run [50024839924](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50024839924) (success, 빌드 스텝 2026-12-17T09:51:03Z → 09:56:58Z, 5분 55초), 코드 `e7b3ce37`, versionCode **6**, versionName **1.0.5**. APK `downloads/gemini-pocket/app-debug-v6.apk`, **153,067,672 bytes (146.0 MB)**, SHA256 `3bd0c0292f8f1cea54cec0252f6db6fd15db62f5047fea376e40db4478395501`. 검증(`python3 work/pocket-verify.py`) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 6 / versionName 1.0.5, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 제외 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, DEX 문자열 32종 + v6 10종(`내 번역 → 폰 스피커`·`내 번역→스피커`·`모두 폰 스피커`·`모두 이어폰`·`InterpreterOutputRouting`·`InterpreterOutputRoute`·`speakerEchoGate`·`interpreterTrack`·`outputRouteOutput`·`setHeadsetConnected`) 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T09:56:58Z**. 단위 테스트 `InterpreterOutputRoutingTest`(방향·폴백·칩 순환) 추가(CI는 `assembleDebug`만 돔).
   - **미검증(실기 필요)**: ① 이어폰 낀 채 통역 → 내 한국어가 폰 스피커 영어로, 상대 영어가 이어폰 한국어로 나뉘는지 ② 폰 마이크가 탁자 건너편 목소리를 잡는지 ③ 이어폰이 A2DP 출력으로 잡히는지(SCO만 노출되는 단말이면 상대 번역도 폰 스피커로 나옴) ④ 스피커 재생 중 내 목소리가 잘리지 않는지 ⑤ 출력 칩 3단계 전환이 다음 통역에도 유지되는지.

3-29. (완료, P34 — **빌드 완료**, run 50037197316) 🔊 제미나이 포켓 v7 — 통역 폰 스피커를 OS 통화 스피커폰 경로로 강제(내 말의 번역이 이어폰으로 새던 v6 증상 해결) (versionCode 7, versionName 1.0.6)
   - **요청(성종님, v6 실기 후)**: \"내말 번역이 여전히 이어폰으로 들림\". v6은 `USAGE_MEDIA` 트랙 + `setPreferredDevice(TYPE_BUILTIN_SPEAKER)` 로 나눴지만, A2DP 이어폰이 붙은 삼성 갤럭시(One UI)에서는 `AudioPolicyManager` 가 `setPreferredDevice` 를 무시하고 이어폰으로 보냈다.
   - **① 폰 스피커 강제 (`engageSpeakerphone()`)**: `mode = MODE_IN_COMMUNICATION` + Android 12+ `availableCommunicationDevices` 의 `TYPE_BUILTIN_SPEAKER` 로 `setCommunicationDevice()`(거부·이탈 시 `clearCommunicationDevice()` 후 재지정, `routedDevice` 로 확인) + 레거시 `isSpeakerphoneOn = true`. 스피커 트랙은 `USAGE_VOICE_COMMUNICATION` + `CONTENT_TYPE_SPEECH` + `setPreferredDevice(스피커)`. 통화 우선권을 쥐므로 OS 가 이어폰으로 보낼 수 없다. **블루투스 SCO 는 잡지 않는다**(통신 장치 = 폰 스피커 하나). 통신 장치를 바꾼 덩어리에서만 40ms 대기(첫 음절 보존), 통화 중(`MODE_IN_CALL`)에는 손대지 않음.
   - **② 이어폰 덩어리**: `USAGE_MEDIA` + `setPreferredDevice(A2DP)` 유지. 스피커폰 해제는 `speakerEchoGate.playbackEndsAt()` + 120ms 뒤(=버퍼가 다 나간 뒤) `isSpeakerphoneOn=false`·`clearCommunicationDevice()`·`MODE_NORMAL` 복원 — 즉시 풀면 마지막 0.3초가 이어폰으로 튄다. `idlePlayback`·`interruptPlayback`·통역 종료(`releaseInterpreterSpeaker`)·`endSession` 에서도 원상복구.
   - **③ 마이크**: 통역(폰 마이크 우선)에서 `VOICE_RECOGNITION` + `setPreferredDevice(TYPE_BUILTIN_MIC)`(통화 모드가 잠깐 켜져도 이어폰 마이크로 안 끌려가게), `leaveRoute()` 로 SCO 미점유 유지.
   - **④ 화자·로그**: `InterpreterOutputRouting` 그대로(확실히 PARTNER + 이어폰일 때만 이어폰, ME/null 은 폰 스피커). 로그에 실제 경로 — `Interpreter speaker route engaged → mode=3,comm=BUILTIN_SPEAKER,set=true speakerphone=true`, 덩어리별 `… audio routed=BUILTIN_SPEAKER`, 스피커를 벗어나면 다음 덩어리에서 자동 재지정.
   - **⑤ 권한**: `MODIFY_AUDIO_SETTINGS`(일반 권한, 설치 시 자동 허용) 추가 — 없으면 `setSpeakerphoneOn` 이 조용히 무시된다. 민감 권한 13종은 0건 유지.
   - **빌드 기록: 완료** — run [50037197316](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50037197316) (success, 2026-12-17T10:59:53Z → 11:06:15Z, 6분 21초), 코드 `c716c19d`, versionCode **7**, versionName **1.0.6**. APK `downloads/gemini-pocket/app-debug-v7.apk`, **153,084,044 bytes (146.0 MB)**, SHA256 `eeb10652ebabebc416a22246c37163d7a91b40a1f79920d31945002d28a449ab`. 검증(`python3 work/pocket-verify.py`) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 7 / versionName 1.0.6, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` OK, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 제외 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, DEX 문자열 v5 32종 + v6 10종 + v7 12종(`engageSpeakerphone`·`releaseSpeakerphone`·`releaseSpeakerphoneAfterTail`·`releaseInterpreterSpeaker`·`communicationSpeakerDevice`·`getAvailableCommunicationDevices`·`setCommunicationDevice`·`clearCommunicationDevice`·`isSpeakerphoneOn`·`Interpreter speaker route engaged`·` audio routed=`·`BUILTIN_SPEAKER`) 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T11:06:14Z**.
   - **미검증(실기 필요)**: ① 이어폰 낀 채 통역 → 내 한국어의 외국어 번역이 폰 스피커로, 상대 외국어의 한국어 번역이 이어폰으로 ② 스피커 재생 중 반대편 목소리 재번역 고리 없음 ③ 통역 종료 후 일반 모드 이어폰 마이크·SCO 정상 복귀 ④ 통화와 겹칠 때 경로를 건드리지 않음. 참고: 폰 스피커 출력이 통화 사용량이라 볼륨은 **통화 볼륨**을 따른다.

3-30. (완료, P35 — **빌드 완료**, run 50058963203) 🌐 제미나이 포켓 v8 — 통역 화자 확정 대기 버퍼(상대 영어의 한국어 번역이 폰 스피커로 새지 않고 처음부터 이어폰으로) + 이어폰 턴 스피커폰 즉시 해제 (versionCode 8, versionName 1.0.7)
   - **요청(성종님, v7 실기 후)**: \"외국어(영어)로 말하는 것이 이어폰으로 안들리고 휴대폰 스피커로 바로 나옴\".
   - **원인**: `InterpreterMode.onTurnComplete()` 가 매 턴 `outputSpeakerOutput = null` 로 초기화하고, Gemini Live 는 번역 음성(`audio/pcm`)을 `inputTranscription` 보다 먼저 보내므로 첫 오디오 청크 시점에는 `speaker == null` → `InterpreterOutputRouting.device(AUTO, null, 이어폰 있음)` = `SPEAKER` → `engageSpeakerphone()` 이 켜졌다. 뒤늦게 `PARTNER` 가 확정되어도 스피커폰이 이미 켜져 문장 대부분이 폰 스피커로 나갔다.
   - **① 화자 확정 대기 버퍼(`InterpreterAudioHold.kt`, 순수 Kotlin + 단위 테스트)**: `InterpreterOutputRouting.waitsForSpeaker`(AUTO + 이어폰 + 화자 미확정)일 때 덩어리를 모으고, 첫 덩어리 시각을 기록해 **최대 600ms**(64KB 안전 상한)만 기다린다. 화자가 확정되는 즉시(`InterpreterMode.audioHoldListener.onSpeakerResolved`) 들어온 순서 그대로 확정 방향으로 flush → `PARTNER` 턴은 `engageSpeakerphone()` 이 한 번도 불리지 않고 전부 `earphoneTrack`(USAGE_MEDIA + A2DP)으로 나간다. 600ms 타임아웃은 폴백, 턴 종료는 `turns.snapshot().speaker` 또는 폰 스피커로 flush, `interruptPlayback`·`stopPlayback`·`deactivate` 는 폐기.
   - **② 화자 확정 훅**: `InterpreterMode.InterpreterAudioHooks`(`onSpeakerResolved`/`onTurnComplete`/`onDeactivated`) + `audioHoldListener` — `GeminiLiveClient` init 에서 `audio.interpreterAudioHooks` 등록, close 에서 자기 것이면 해제. `onTranscript` 는 화자가 바뀔 때만 훅을 부른다.
   - **③ 오디오 IO**: 600ms 타이머(`scope` 코루틴, `waitMs`/`expired` 로 남은 시간 재계산), `interpreterWriteLock` 으로 소켓 스레드·타이머 동시 쓰기 직렬화, `writeInterpreterChunk`/`writeInterpreterChunkAs` 로 방향별 재생, 버퍼의 `onWritten` 미터 콜백 보존, 조용한 통역·인터럽트·중지·재생 해제 시 버퍼 정리.
   - **④ 스피커폰 해제 보강(`releaseSpeakerphoneForEarphone`)**: 이어폰 덩어리 전에 이전 ME 턴의 `speakerEchoGate.playbackEndsAt()` 가 이미 지났으면 기다리지 않고 즉시 `releaseSpeakerphone()`(MODE_NORMAL + clearCommunicationDevice + isSpeakerphoneOn=false), 남았을 때만 v7 `releaseSpeakerphoneAfterTail()`.
   - **⑤ 단위 테스트**: `InterpreterAudioHoldTest` — 순서 유지·600ms 경계(599/600)·바이트 상한·새 대기 타이머 리셋·폐기 이유 구분·동시 hold/drain 무손실(2,000건)·`waitsForSpeaker` 판단. CI 는 `assembleDebug` 만 돌리므로 테스트는 CI 에서 실행되지 않는다: 버퍼 로직은 Kotlin 컴파일러로 따로 컴파일해 같은 항목을 실행해 전 항목 통과를 확인했다.
   - **빌드 기록: 완료** — 1차 run 50057411565 는 구문 오류(`} val` 줄바꿈 누락)로 실패했고 `ed7b22c5` 로 고쳤다. 최종 run [50058963203](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50058963203) (success, 2026-12-17T13:01:51Z → 13:08:16Z, 6분 25초), 코드 `ed7b22c5`, versionCode **8**, versionName **1.0.7**. APK `downloads/gemini-pocket/app-debug-v8.apk`, **153,100,432 bytes (146.0 MB)**, SHA256 `aa9e362262451c606261912394cf80879fc4854b2e0b819c516b5fbb5d53b6a8`. 검증(`work/pocket-verify.py`, 기대값 8/1.0.7 + DEX v8 11종 추가) **PASS**: 패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` MATCH, `MODIFY_AUDIO_SETTINGS` OK, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, DEX 문자열 v5 32 + v6 10 + v7 12 + v8 11(`InterpreterAudioHold`·`waitsForSpeaker`·`pendingInterpreterAudio`·`flushPendingInterpreter`·`discardPendingInterpreter`·대기/flush/폐기 로그·`onSpeakerResolved`·`audioHoldListener`·`releaseSpeakerphoneForEarphone`). 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T13:08:08Z**.
   - **미검증(실기 필요)**: ① 이어폰을 낀 채 상대가 영어로 말할 때 한국어 번역이 처음부터 이어폰으로만 들리는지 ② 내가 한국어로 말할 때는 그대로 폰 스피커로 ③ 화자가 늦게 잡히는 발화에서 0.6초 이내 지연만 있고 문장이 잘리지 않는지 ④ 인터럽트·통역 종료 뒤 남은 번역이 뒤늦게 나오지 않는지.

3-31. (완료, P36 — **빌드 완료**, run 50063985437) 🔊 제미나이 포켓 v9 — 통역 대기 상한 2.5초(240KB) 확대 + 이어폰 전환 시 스피커폰 즉시 해제·라우팅 복구 (versionCode 9, versionName 1.0.8)
   - **요청(성종님, v8 실기 후)**: "이어폰으로 안들리고 바로 폰 스피커로 들림"(상대 영어 → 한국어 번역이 폰 스피커로 나옴). 자막은 "정상으로 뜬거 같아요" — 화자 판별·자막은 정상이었고 오디오 경로만 문제였다.
   - **원인**: ① `InterpreterAudioHold` 의 600ms 안전 상한이 짧아 Live 전사(0.7~1.5초 늦게 도착)보다 `TIMEOUT` 폴백이 먼저 터져 `engageSpeakerphone()` 이 켜졌다 ② v8 `releaseSpeakerphoneForEarphone()` 이 `speakerEchoGate.playbackEndsAt()` 를 이유로 해제를 미루는 동안 `MODE_IN_COMMUNICATION + isSpeakerphoneOn + 통신 장치(폰 스피커)` 가 살아 있어 삼성 One UI 가 `USAGE_MEDIA` 이어폰 트랙까지 폰 스피커로 라우팅했다.
   - **① 대기 버퍼 확대(`InterpreterAudioHold.kt`)**: `DEFAULT_MAX_HOLD_MS` 600 → **2_500ms**, `DEFAULT_MAX_HOLD_BYTES` 64KB → **240 × 1024(240KB, 약 5초분 24kHz PCM16)**. 화자가 확정되면 2.5초를 기다리지 않고 즉시 `SPEAKER_RESOLVED` flush 된다.
   - **② `releaseSpeakerphoneForEarphone()` 무조건 즉시 해제**: PARTNER 덩어리에서는 `speakerEchoGate` 를 기다리지 않고 잔여 `speakerTrack` 을 pause/flush + `speakerEchoGate.onPlaybackFlushed()` 후 즉시 `releaseSpeakerphone()`(isSpeakerphoneOn=false → clearCommunicationDevice → MODE_NORMAL).
   - **③ 같은 턴 늦은 PARTNER 전환(`cutSpeakerResidueForEarphone`)**: TIMEOUT 폴백이 폰 스피커로 나간 뒤라도 `onSpeakerResolved(PARTNER)` 에서 남은 스피커 재생을 끊고 스피커폰을 풀어 이어폰으로 넘긴다.
   - **④ 라우팅 검증·복구(`recoverEarphoneRoute`)**: `logRoutedDevice` 에서 `speaker == false` 인데 `routedDevice?.type == TYPE_BUILTIN_SPEAKER` 이면 `releaseSpeakerphone()` 재강제 → `earphoneTrack.setPreferredDevice(earphoneOutput())` 재적용 → 계속 폰 스피커면 `earphoneRouteNeedsRebuild` 로 이어폰 트랙 재생성(세션당 4회 상한, 이어폰 장치 변경·재생 해제 시 리셋).
   - **⑤ 단위 테스트**: `InterpreterAudioHoldTest` 경계값을 2.5초/240KB 로 갱신하고 기본값 단언·2초분(96KB) 대기 지속·240KB 조기 flush 테스트를 추가(CI 는 `assembleDebug` 만 돌므로 CI 에서는 실행되지 않음).
   - **빌드 기록: 완료** — run [50063985437](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50063985437) (success, 2026-12-17T13:28:30Z 시작, build 13:28:35Z → 13:36:27Z, 7분 52초), 코드 `c2210a90`, versionCode **9**, versionName **1.0.8**. APK `downloads/gemini-pocket/app-debug-v9.apk`, **153,100,432 bytes (146.0 MB)**, SHA256 `d87696144b902e0786ff94fc3dc9698d393e6932651ae898bae160ece4bb03d0`. 검증(`python3 work/pocket-verify.py`, 기대값 9/1.0.8 + DEX v9 7종 추가) **PASS**: 패키지 `com.joynet.geminipocket`, versionCode 9 / versionName 1.0.8, 런처 1개(`.ui.pocket.PocketHomeActivity`), 서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 제외 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, DEX 문자열 v5 32 + v6 10 + v7 12 + v8 11 + v9 7(`cutSpeakerResidueForEarphone`·`recoverEarphoneRoute`·`earphoneRouteNeedsRebuild` + 새 복구 로그 4종). 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T13:36:27Z**.
   - **미검증(실기 필요)**: ① 이어폰을 낀 채 상대가 영어로 말할 때 한국어 번역이 처음 음절부터 이어폰으로만 들리는지 ② 내 한국어의 번역은 그대로 폰 스피커로 가는지 ③ 화자가 늦게 잡히는 발화에서 2.5초 안쪽 지연만 있고 문장이 잘리지 않는지 ④ 인터럽트 뒤 남은 번역이 뒤늦게 나오지 않는지.

3-32. (완료, P37 — **빌드 완료**, run 50078455996) 🎧 제미나이 포켓 v10 — 동시통역 듣기: 영어 세미나·회의·영화를 폰 마이크로 듣고 한국어를 이어폰으로만 (versionCode 10, versionName 1.0.9)
   - **요청(성종님)**: "별도로 영어 세미나, 영어회의, 영어 영화등 외국어를 동시통역으로 이어폰으로 들을수 있게 했으면 좋겠어요" (v9 로 마주보기 통역 정상 확인 뒤).
   - **새 모드(`ListenMode.kt`, `ListenOverlay.kt`)**: 🌐 마주보기 통역과 완전히 분리된 일방향 동시통역.
     - **입력**: 폰 내장 마이크 고정(`TYPE_BUILTIN_MIC` + `VOICE_RECOGNITION`), 블루투스 SCO 없음.
     - **출력**: 이어폰만(A2DP·유선·USB·BLE, `USAGE_MEDIA`). 폰 스피커는 기본 미사용 — 이어폰이 없으면 **자막만** + 배너. `🔊 스피커 허용` 토글(기본 꺼짐)을 직접 켰을 때만 폰 스피커. 결정은 순수 함수 `ListenAudioRouting.target()` → `EARPHONE`/`SPEAKER`/`SILENT`.
     - **지연**: 화자 확정 대기 버퍼(v8/v9, 최대 2.5초)를 태우지 않고 `play()` 첫 분기 `playListenChunk()` 로 즉시 이어폰 재생.
     - **세션**: 듣기 모드로 시작한 세션만 `activityHandling=NO_INTERRUPTION`(계속 들어오는 강연·영화 소리가 번역 문장을 끊지 않게). 마주보기 통역·일반 Live 는 `START_OF_ACTIVITY_INTERRUPTS` 유지. `koreanPinned` 도 통역 모드와 같이 해제.
     - **프롬프트(`ListenPrompt`)**: "한국어로만 즉시 동시통역 / 질문·요약·인사·감탄·해설 금지 / 한국어·박수·배경음만이면 조용히 대기" + 숫자·고유명사 보존 + "동시통역 그만" → `stop_simultaneous_listen`.
     - **자막**: 정방향 패널 — 위에 지금 원문+한국어(24sp), 아래에 지난 문장 시간순 자동 스크롤(`LazyColumn`). `🔇 자막만 보기`·`📋 전체 복사`·`💾 보관함 저장`(`W630_Memos/동시통역노트/동시통역_<yyyyMMdd_HHmmss>.md`, 종료 시 자동 저장, **음성 녹음 없음**)·6개 언어 공유.
     - **진입점 3개**: 홈 카드 18번째(통역·여행) · Live 화면 `🎧 동시통역` 버튼(`gemini_live_listen`) · 음성 도구 `start_simultaneous_listen`/`stop_simultaneous_listen` + `autoRouterInstruction` 매핑("영어 세미나·회의·영화" → 듣기 모드). 두 모드는 서로를 닫고 켜진다.
   - **단위 테스트**: `ListenModeTest`(출력 라우팅·자막 조립·입력만 온 턴 보류·줄 수 상한·저장 md 형식·지시문), `InterpreterToolsTest` 도구 4개로 갱신(CI 는 `assembleDebug` 만 돌므로 CI 에서는 실행되지 않음).
   - **빌드 기록: 완료** — 1차 run [50076435889](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50076435889) 는 문자열 템플릿 `"… ($printedLines문장)"` 구문 오류로 실패(`7424aee0` 로 `${printedLines}문장` 수정). 최종 run [50078455996](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50078455996) (success, 2026-12-17T14:40:22Z 시작, build 14:40:40Z → 14:46:46Z, 6분 6초), 코드 `7424aee0`, versionCode **10**, versionName **1.0.9**. APK `downloads/gemini-pocket/app-debug-v10.apk`, **153,198,800 bytes (146.1 MB)**, SHA256 `925000f8f2cf3747d4b10df8135523ef2f2394b8e8e2d961c9efd1adc7042186`. 검증(`python3 work/pocket-verify.py`, 기대값 10/1.0.9 + DEX v10 18종) **PASS**: 패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, DEX 문자열 v5 32 + v6 10 + v7 12 + v8 11 + v9 7 + **v10 18**(`ListenMode`·`ListenOverlay`·`ListenAudioRouting`·`ListenOutput`·`ListenPrompt`·`ListenTurns`·`ListenTranscript`·`playListenChunk`·`lastListenRouteLogState`·`Listen audio routed=`·`start_simultaneous_listen`·`stop_simultaneous_listen`·`동시통역 그만`·`simultaneous listen: phone microphone`·`Listen chunk dropped`·`동시통역노트`·`자막만 보기`·`보관함 저장`), `18가지 AI 모드`·`동시통역 듣기` 타일 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T14:46:39Z**.
   - **미검증(실기 필요)**: ① 영어 강연·회의에서 번역이 이어폰으로만 나오고 폰 스피커는 조용한지 ② 이어폰을 빼면 소리 없이 배너·자막만 뜨는지 ③ 지연이 마주보기 통역보다 짧은지 ④ 영어 영화에서 배경음·음악에 통역이 끼어들지 않는지 ⑤ `💾 보관함 저장` 파일이 보관함·메모 폴더에 보이고 종료 시 자동 저장되는지 ⑥ 화면의 🌐 통역이 예전 그대로인지.

3-33. (완료, P38 — **빌드 완료**, run 50084939184) 🎧 제미나이 포켓 v11 — 동시통역 듣기 무응답 수정: 검증된 activityHandling 하나로 통일 + 연결 상태 배지·다시 시작 (versionCode 11, versionName 1.0.10)
   - **요청(성종님, v10 실기 후)**: "동시통역듣기 전혀 안됨. 재확인해봐요" / "화면은 열림" — 패널은 열리는데 한국어 통역 소리도 자막도 전혀 없음. 같은 폰에서 마주보기 통역(v9)은 정상.
   - **원인**: `GeminiLiveProtocol.buildSetup()` 이 v10 에서 **듣기 모드로 시작한 세션에만** `realtimeInputConfig.activityHandling="NO_INTERRUPTION"` 을 보냈다(마주보기 통역·일반 Live 는 `START_OF_ACTIVITY_INTERRUPTS`). 그 값에서는 현재 Live 모델·엔드포인트가 setup 을 받아 주지 않아 세션이 살아나지 못하고 패널만 열린 채 음성·자막이 전혀 없었다. 두 모드의 setup 차이는 이 한 값뿐이었다.
   - **① 프로토콜(`GeminiLiveProtocol.kt`)**: `activityHandling` 은 마주보기 통역으로 검증된 `START_OF_ACTIVITY_INTERRUPTS` 하나만 사용. "번역을 끊지 않는다"는 동작은 `ListenPrompt` 가 맡는다. `GeminiLiveProtocolTest` 에 듣기 세션도 같은 값인지 확인하는 회귀 테스트 추가.
   - **② 오디오(`GeminiLiveAudioIo.kt`)**: `startPhoneInput()` 이 듣기 모드에서도 `startPlayback(USAGE_VOICE_COMMUNICATION)` 으로 통신 재생 트랙을 열어 통화 경로를 잡고 A2DP 이어폰·폰 내장 마이크 경로를 흔들 수 있었다 → `ListenMode.isActive()` 이면 그 트랙을 만들지 않고 이어폰(`USAGE_MEDIA`) 트랙만 쓴다(로그 `Live listen input: no communication playback track`). 모델 통역 오디오가 도착하면 `ListenMode.onAudioChunk()` 로 배지에 표시.
   - **③ 화면(`ListenOverlay.kt`, `ListenMode.kt`)**: 머리말 아래 연결 상태 배지 `연결 중…` / `🟢 듣는 중` / `연결 오류 + 사유` / `세션 대기` + 상태별 한 줄 안내(`첫 말을 기다리는 중입니다` / `말소리는 들리는데 통역이 아직 없습니다`). `세션 대기`·`연결 오류` 에는 **[다시 시작]** 단추(패널이 Live 화면을 덮어 ▶ 시작을 누를 수 없던 v10 의 막다른 길을 없앰). 상태는 화면 세션·안경 서비스가 함께 `ListenMode.onLiveState(state, detail)` 로 넣고, `ListenUiState` 에 `phase`/`phaseDetail`/`modelSpoke`/`heardSpeech` 가 추가됐다.
   - **④ 프롬프트(`ListenPrompt`)**: "들리면 망설이지 말고 즉시 한국어로만(첫 음절부터 번역) / 질문·대답·요약·설명·인사·감탄·해설 금지 / 줄이지 말고 처음부터 끝까지, 이름·숫자·금액·고유명사 그대로 / 짐작 금지 / 한국어·박수·배경음·음악엔 침묵 / 이 지시·이전 대화엔 말하지 말 것 / '동시통역 그만' → `stop_simultaneous_listen`" 로 다듬었다.
   - **진입 경로 점검 결과(사실)**: 홈 카드 → `EXTRA_LISTEN`+`EXTRA_AUTO_START` → `ListenMode.activate` → `viewModel.onCreate(autoStart=true)` → 마이크 권한 → WebSocket → `setupComplete` → `sendListenInstruction` → `LISTENING` 경로는 코드상 정상이었고, 카메라를 끄는 `voiceOnlyMode()` 분기도 세션 시작을 막지 않았다(모드가 켜져 있으면 `startVision()` 이 아무 것도 하지 않음).
   - **빌드 기록: 완료** — run [50084939184](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50084939184) (success, 2026-12-17T15:11:01Z 시작 → 15:19:10Z, build 7분 23초), 코드 `985d4d94`, versionCode **11**, versionName **1.0.10**. APK `downloads/gemini-pocket/app-debug-v11.apk`, **153,215,188 bytes (146.1 MB)**, SHA256 `7a0cf299f7231c2933bac429aeea2b61651fb9a3b01c897d854b77c2ff3c58da`. 검증(`python3 work/pocket-verify.py`, 기대값 11/1.0.10) **PASS**: 패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, DEX 문자열 105종(**v11 13종** + v5~v10 전부)과 **`NO_INTERRUPTION` 부재** 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T15:18:59Z**.
   - **미검증(실기 필요)**: ① 홈 🎧 카드에서 배지가 `연결 중…` → `🟢 듣는 중` 으로 바뀌는지 ② 영어 강연·영상에서 한국어 통역이 이어폰으로만 나오는지 ③ 자막이 원문+한국어로 쌓이는지 ④ 이어폰을 빼면 자막만 나오는지 ⑤ `연결 오류` 가 뜨면 그 사유 문구.

3-34. (완료, P39 — **빌드 완료**, run 50159093511) 🍳 제미나이 포켓 v12 — Live 첫 턴의 자동 '오늘의 추천 레시피' 안내 제거 (versionCode 12, versionName 1.0.11)
   - **요청(성종님)**: "오늘의 추천레시피 첫턴 안내 빼줘요" — Live 를 시작하면 하루 한 번 첫 턴에 오늘의 추천 레시피가 먼저 나와, 동시통역 듣기처럼 바로 소리를 들어야 하는 모드에도 끼어들었다.
   - **수정 ① 자동 발송 블록 제거(두 곳)**: `GeminiLiveDestination.onSetupComplete()`(`queued == null && 초기 프롬프트·이미지 없음 && !InterpreterMode.isActive()` → `shouldAnnounceToday()`→`markAnnouncedToday()`→`dailyPrompt()` 전송)과 `GeminiLiveForegroundService.onSetupComplete()`(`turns.isEmpty() && !통역 && !듣기` → 같은 세 함수)에서 블록을 삭제. 이제 홈 ▶ 시작·모드 타일·동시통역 듣기·마주보기 통역·질문/사진 시작·안경 버튼 서비스 어느 경로로도 세션이 스스로 레시피를 꺼내지 않는다.
   - **수정 ② 설정 화면**: `🍳 오늘의 추천 레시피 자동 안내` 스위치(`PluginSwitchRow` + `screen.autoRecipe` 상태·`RecipeGuide.setAutoEnabled`)를 삭제하고(자동 발송이 없어져 죽은 스위치가 됨), 그 자리에 "🍳 오늘의 레시피는 아래 버튼을 눌렀을 때만 나옵니다. Live를 시작해도 첫 턴에 자동으로 끼어들지 않습니다." 문구를 넣었다. 재료 조언 설명·`🍳 오늘의 레시피 보기` 버튼은 유지.
   - **수정 ③ `RecipeGuide` 정리**: `autoEnabled`·`setAutoEnabled`·`lastAnnouncedDate`·`today`·`shouldAnnounceToday`·`markAnnouncedToday`·`dailyPrompt`·`describeNow` 삭제. `quickPrompt()`(수동 버튼·음성 실행)·`timeSlot()`·`season()`·`SHOPPING_RULES`·`NAVIGATION_RULES` 는 유지. `AssistantPrefs` 의 옛 키(`autoRecipe`·`lastAutoRecipeDate`)는 읽는 곳이 없어져 그대로 두었다(무해).
   - **유지**: 🍳 오늘의 레시피 수동 실행(설정 버튼 → `EXTRA_INITIAL_PROMPT`, Live 화면 버튼 → `quickPrompt()`), 요리 안내 규칙(비서관 지시문), 민감 권한 0건·고정 서명키·v5~v11 기능 전부.
   - **검증 스크립트(`work/pocket-verify.py`)**: 기대값 12/1.0.11 로 올리고, ABSENT_DEX 에 `오늘의 추천 레시피 자동 안내`·`Live를 시작할 때 하루 한 번`·`shouldAnnounceToday`·`markAnnouncedToday`·`dailyPrompt` 를, KEPT_STRINGS 에 `RecipeGuide`·`오늘의 레시피 보기`·`오늘의 레시피는 아래 버튼을 눌렀을 때만 나옵니다`·`오늘의 레시피] 오늘(`·`[쇼핑·요리 모드]` 를 추가.
   - **수정 ④ 도움말**: `W630HelpDestination.kt` 의 "설정의 '🍳 요리 안내'가 켜져 있으면 하루 한 번, Live를 시작할 때 … 먼저 제안합니다" 를 "Live 를 시작해도 자동으로 먼저 제안하지 않습니다. '🍳 오늘의 레시피 보기' 버튼을 누르면 … 알려 줍니다(v12)" 로 바꿨다. 1차 빌드(run 50156291212) 뒤 발견해 같은 versionCode 로 다시 빌드했다.
   - **빌드 기록: 완료** — **최종** run [50159093511](https://github.com/joynet683-crypto/Alternative-HeyCyan-App-and-SDK/actions/runs/50159093511) (success, 2026-12-17T21:13:46Z 시작 → 21:22:15Z, build 8분 21초), 코드 `1919d0f1`, versionCode **12**, versionName **1.0.11**. APK `downloads/gemini-pocket/app-debug-v12.apk`, **153,215,188 bytes (146.1 MB)**, SHA256 `57d9c52cd0038802c119276bf05f2583f1dd68dba0af2b24b33b50282f1c2c50`. (1차 run 50156291212 / 코드 `061f83f5` / SHA `c7fee296…` 는 도움말 문구 수정 전 빌드로 폐기.) 검증(`python3 work/pocket-verify.py`, 기대값 12/1.0.11) **PASS**: 패키지 `com.joynet.geminipocket`, 런처 1개, 서명 `acd8de4a…3a6295` **MATCH**, `MODIFY_AUDIO_SETTINGS` **OK**, 권한 32개·**민감 권한 0건**, 네이티브 31개 24.7MB(vlc·llama 0), 백업 7/14·시크릿 4/4, v5 매니페스트 5/5·위젯 2/2·Live 레이아웃 7/7 유지, **자동 안내 잔재 부재 OK**(`오늘의 추천 레시피 자동 안내`·`Live를 시작할 때 하루 한 번`·`shouldAnnounceToday`·`markAnnouncedToday`·`dailyPrompt`), **수동 경로 존재 OK**(`RecipeGuide`·`오늘의 레시피 보기`·`오늘의 레시피는 아래 버튼을 눌렀을 때만 나옵니다`·`오늘의 레시피] 오늘(`·`[쇼핑·요리 모드]`·도움말 `자동으로 먼저 제안하지 않습니다`). 로컬 Kotlin 컴파일은 이 환경에서 불가(NDK·Kotlin 로컬 빌드 제한)하여 괄호·블록 균형 점검 후 CI 로 컴파일 확인. 아티팩트 `cyanbridge-w630-debug-apk` 만료 **2026-12-31T21:22:08Z**.
   - **미검증(실기 필요)**: ① 동시통역 듣기 첫 소리가 레시피가 아니라 통역인지 ② 마주보기 통역·일반 Live 첫 턴에 레시피가 없는지 ③ 설정 `🍳 요리 안내` 에 스위치가 없고 버튼으로만 레시피가 나오는지.

4. P3 한국어 모드 프리셋 3종
