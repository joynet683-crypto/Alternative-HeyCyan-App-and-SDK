# 제미나이 포켓 (Gemini Pocket) — 폰 + 블루투스 이어폰 에디션

2026-12-16. W630 안경 빌드(v60, 브랜치 `w630-v60`)에서 갈라져 나온 별도 앱입니다.
안경 연결을 전부 배제하고, 폰 카메라와 블루투스 이어폰(마이크·스피커)만으로 P1~P27의
모든 AI 모드를 쓰는 것을 목표로 합니다.

## 정체성

| 항목 | 값 |
| --- | --- |
| applicationId | `com.joynet.geminipocket` (안경 빌드 `com.joynet.w630gemini`와 별도 앱으로 공존 설치) |
| 앱 이름 | 영문 `Gemini Pocket` · 한국어 `제미나이 포켓` (`values/strings.xml`, `values-ko/strings.xml`) |
| versionCode / versionName | `1` / `1.0.0` |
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
- 나머지 덩치(디버그 dex 110MB, libvlc·libLiteRt·liblitertlm 등 안경/로컬모델 스택)는
  후속 경량화 대상입니다.

## 빌드

`ci/build-w630-apk.sh` 그대로: `Build W630 debug APK` 워크플로가 `main` 푸시에서 실행되고
`android/CyanBridge/app/build/outputs/apk/debug/*.apk`를 아티팩트로 올립니다(14일 보관).
스크립트의 13종 민감 권한 금지 검사와 고정 인증서 지문 대조는 이 에디션에도 그대로 적용됩니다.
