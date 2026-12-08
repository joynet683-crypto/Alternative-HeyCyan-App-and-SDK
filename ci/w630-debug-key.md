# ci/w630-debug.p12 — 고정 디버그 서명 키 (공개)

W630 개인 빌드(`com.joynet.w630gemini`)의 **디버그** APK를 항상 **같은 인증서**로 서명하기 위한
키입니다. 비밀이 아닙니다(공개 저장소에 그대로 올라가 있고, 비밀번호도 안드로이드 기본 디버그
키와 같은 `android`). 목적은 하나입니다. GitHub Actions 러너마다 새 `~/.android/debug.keystore`
를 만들던 예전 방식(P2~P11 빌드는 모두 인증서가 달랐습니다)에서는 폰이 이전 빌드 위에 새 빌드를
설치하지 못하고(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`) 지운 뒤 다시 설치해야 했고, 그러면 저장된
Gemini API 키와 앱 설정이 사라집니다. 이 키로 서명한 빌드는 서명이 바뀌지 않아 **덮어 설치**됩니다.

| 항목 | 값 |
| --- | --- |
| 파일 | `ci/w630-debug.p12` (PKCS12) |
| 별칭(alias) | `androiddebugkey` |
| 저장/키 비밀번호 | `android` |
| 인증서 SHA-256 | `acd8de4a2666eb672bc1258dbaa08cb90f041277904704fe0589ebb1023a6295` |
| 유효 기간 | 2026-01-01 ~ 2056-01-01 |

`android/CyanBridge/app/build.gradle`의 `signingConfigs.w630debug`가 이 파일을 쓰고,
`ci/build-w630-apk.sh`가 빌드 뒤 `apksigner --print-certs`로 인증서 지문을 확인해 위 값과
다르면 빌드를 실패시킵니다.

## 이 키를 쓰면 안 되는 곳

- **릴리스/Play 업로드 서명**: 공개된 키이므로 누구나 같은 인증서로 APK를 만들 수 있습니다.
  개인용 디버그 빌드 전용입니다.
- 다른 패키지·다른 앱.

## 한 번만 필요한 정리

P11(또는 그 이전) APK가 이미 폰에 설치되어 있으면 그 서명은 이 키와 다릅니다. P12를 처음 설치할
때만 `com.joynet.w630gemini`를 한 번 삭제한 뒤 설치하세요(이때 앱 데이터·저장된 API 키가 지워집니다).
그 다음부터는 새 빌드를 그대로 덮어 설치할 수 있습니다.
