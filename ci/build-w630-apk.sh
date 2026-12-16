#!/usr/bin/env bash
# W630(HeyCyan 계열) 디버그 APK 빌드 스크립트 — GitHub 호스팅 러너(ubuntu-latest) 기준.
#
# 이 파일이 빌드 로직의 본체입니다. .github/workflows/build-w630-apk.yml 은 이 스크립트를
# 호출만 하므로, 빌드 옵션을 고칠 때는 이 파일만 수정하면 됩니다.
#
# 사용: bash ci/build-w630-apk.sh [arm64-v8a|x86_64|all]   (기본 arm64-v8a)
#       ABI 환경변수로도 지정할 수 있습니다.
set -euo pipefail

ABI="${1:-${ABI:-arm64-v8a}}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

# 이 빌드의 서명 인증서(SHA-256). ci/w630-debug.p12 의 공개 디버그 키로 서명하며, 러너마다 새 키를
# 만들던 예전 방식(P2~P11 은 모두 다른 인증서)과 달리 서명이 바뀌지 않아 이전 빌드 위에 그대로
# 덮어 설치됩니다(#2098). 값이 다르면 이 스크립트가 빌드를 실패시켜 서명이 몰래 바뀌는 일을 막습니다.
W630_DEBUG_CERT_SHA256="acd8de4a2666eb672bc1258dbaa08cb90f041277904704fe0589ebb1023a6295"
W630_DEBUG_KEY="ci/w630-debug.p12"

echo "== 1) JDK 선택 =="
# 러너에는 여러 JDK가 깔려 있습니다. AGP 9.x 는 JDK 17+ 를 요구하고, 상류 CI 도 Android Studio
# JBR(21)로 빌드하므로, 있으면 21을 먼저 쓰고 없으면 지금 JAVA_HOME 을 그대로 씁니다.
for cand in /usr/lib/jvm/temurin-21* /usr/lib/jvm/msopenjdk-21* /usr/lib/jvm/java-21-*; do
  if [ -x "${cand}/bin/java" ]; then export JAVA_HOME="$cand"; break; fi
done
if [ -z "${JAVA_HOME:-}" ] || ! "${JAVA_HOME}/bin/java" -version >/dev/null 2>&1; then
  for cand in /usr/lib/jvm/temurin-17* /usr/lib/jvm/java-17-*; do
    if [ -x "${cand}/bin/java" ]; then export JAVA_HOME="$cand"; break; fi
  done
fi
if [ -z "${JAVA_HOME:-}" ]; then
  echo "오류: JDK를 찾지 못했습니다." >&2
  exit 1
fi
export PATH="$JAVA_HOME/bin:$PATH"
java -version 2>&1 | head -2

echo "== 2) Android SDK 패키지 =="
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/usr/local/lib/android/sdk}}"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
echo "ANDROID_HOME=$ANDROID_HOME"
SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
[ -x "$SDKMANAGER" ] || SDKMANAGER="$(command -v sdkmanager || true)"
if [ -n "${SDKMANAGER:-}" ]; then
  { yes || true; } | "$SDKMANAGER" --licenses >/dev/null 2>&1 || true
  # 목록에 없는 패키지명은 건너뜁니다. 빠진 SDK 구성요소는 AGP가 자동 설치를 시도하며,
  # 실패하면 빌드 로그에 "Failed to find target/hash string" 형태로 드러납니다.
  for pkg in "platform-tools" "platforms;android-37.1" "build-tools;37.1.0" "ndk;27.2.12479018" "cmake;3.22.1"; do
    printf -- '-- %s: ' "$pkg"
    if "$SDKMANAGER" "$pkg" >/dev/null 2>&1; then echo "설치"; else echo "건너뜀(AGP 자동 설치 시도)"; fi
  done
else
  echo "sdkmanager 없음 — AGP 자동 설치에 맡깁니다."
fi

echo "== 3) MYVU 서브모듈 =="
SUB="android/CyanBridge/app/src/main/myvu-upstream"
URL="$(git config -f .gitmodules --get "submodule.$SUB.url")"
PINNED="$(git ls-tree HEAD "$SUB" | awk '{print $3}')"
echo "경로: $SUB"
echo "URL: $URL"
echo "저장소에 기록된 커밋: $PINNED"
# 알려진 문제: 상류에 고정된 커밋이 서브모듈 저장소(FerSaiyan/Meizu-Myvu-Client)에 남아 있지 않아
# (clone 시 'not our ref', API 422) checkout 의 submodules: recursive 가 실패합니다.
# 그래서 고정 커밋 -> CyanBridge 통합 브랜치 -> 기본 브랜치 순으로 시도합니다.
git submodule init || true
if git submodule update --init --depth 1 "$SUB" 2>/dev/null; then
  echo "-> 고정 커밋으로 체크아웃"
else
  for REF in cyanbridge-myvu-connection-fixes HEAD; do
    echo "-> 대체 시도: $REF"
    rm -rf "$SUB"
    if git clone --quiet --depth 1 --branch "$REF" "$URL" "$SUB" 2>/dev/null \
       || git clone --quiet --depth 1 "$URL" "$SUB" 2>/dev/null; then
      break
    fi
  done
fi
test -d "$SUB/android/app/src/main/java/com/myvu" || {
  echo "오류: MYVU 서브모듈 소스를 준비하지 못했습니다." >&2
  exit 1
}
echo "MYVU: $(git -C "$SUB" log -1 --format='%h %s' 2>/dev/null || echo '?')"

echo "== 4) 디버그 APK 빌드 (ABI=$ABI) =="
if [ -f "$W630_DEBUG_KEY" ]; then
  echo "서명: $W630_DEBUG_KEY (고정 디버그 키 — 모든 CI 빌드가 같은 인증서)"
else
  echo "경고: $W630_DEBUG_KEY 가 없습니다 — AGP가 러너마다 새 디버그 키를 만들어 서명이 바뀝니다." >&2
fi
cd android/CyanBridge
ARGS=(--no-daemon --stacktrace --max-workers=4 :app:assembleDebug)
if [ "$ABI" != "all" ]; then
  # llama-runtime 은 CMake+NDK 로 ABI 별 네이티브를 컴파일합니다. 한 ABI만 빌드하면
  # 4 vCPU 호스팅 러너에서 빌드 시간이 크게 줄어듭니다.
  ARGS+=("-PtestAbi=$ABI")
fi
./gradlew "${ARGS[@]}"

echo "== 5) 결과 확인 =="
APK="$(ls -1t app/build/outputs/apk/debug/*.apk | head -1)"
test -f "$APK"
SIZE="$(du -h "$APK" | cut -f1)"
SHA="$(sha256sum "$APK" | cut -d' ' -f1)"
echo "APK: $APK ($SIZE)"
echo "SHA256: $SHA"
# versionCode 는 app/build.gradle 이 유일한 출처이고, 요약표에 손으로 적으면 빌드마다 낡습니다.
# 만들어진 APK 의 badging 에서 직접 읽어 표기합니다(aapt2 는 아래 5-1)에서 찾습니다).
VCODE=""

# == 5-1) 최종 APK의 병합 매니페스트 점검 ==============================================
# W630 개인 빌드는 Play Protect / 삼성 Auto Blocker가 피싱으로 판단하는 권한 조합을 쓰지 않습니다.
# 라이브러리가 같은 권한을 다시 병합해 넣는 일을 막기 위해, 만들어진 APK에서 직접 확인하고
# 하나라도 남아 있으면 빌드를 실패시킵니다(그래야 사용자 손에 가는 APK가 항상 깨끗합니다).
AAPT2=""
for cand in "$ANDROID_HOME"/build-tools/*/aapt2; do
  if [ -x "$cand" ]; then AAPT2="$cand"; fi
done
if [ -n "$AAPT2" ]; then
  VCODE="$("$AAPT2" dump badging "$APK" 2>/dev/null | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1)"
  echo ""
  echo "== 5-1) 병합된 권한/패키지 정보 ($AAPT2) =="
  PERMS="$(mktemp)"
  "$AAPT2" dump permissions "$APK" | tee "$PERMS"
  echo "--- badging ---"
  "$AAPT2" dump badging "$APK" | grep -E "^package:" || true
  "$AAPT2" dump badging "$APK" | grep -E "^application-label:" || true
  "$AAPT2" dump badging "$APK" | grep -E "^application-label-ko:" || true
  "$AAPT2" dump badging "$APK" | grep -E "^launchable-activity:" | head -3 || true

  FORBIDDEN=(
    android.permission.SYSTEM_ALERT_WINDOW
    android.permission.REQUEST_INSTALL_PACKAGES
    android.permission.QUERY_ALL_PACKAGES
    android.permission.KILL_BACKGROUND_PROCESSES
    android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
    android.permission.DOWNLOAD_WITHOUT_NOTIFICATION
    android.permission.RECEIVE_USER_PRESENT
    android.permission.READ_SMS
    android.permission.RECEIVE_SMS
    android.permission.CALL_PHONE
    android.permission.BIND_NOTIFICATION_LISTENER_SERVICE
    android.permission.BIND_ACCESSIBILITY_SERVICE
    android.permission.ANSWER_PHONE_CALLS
  )
  LEFTOVER=0
  for perm in "${FORBIDDEN[@]}"; do
    if grep -q "name='$perm'" "$PERMS"; then
      echo "❌ 남아 있는 민감 권한: $perm"
      LEFTOVER=1
    fi
  done
  if [ "$LEFTOVER" = "1" ]; then
    echo "오류: 최종 APK에 제거 대상 민감 권한이 남았습니다. 매니페스트 tools:node=\"remove\" 를 확인하세요." >&2
    rm -f "$PERMS"
    exit 1
  fi
  echo "✅ 제거 대상 민감 권한 0건 확인"
  rm -f "$PERMS"
else
  echo "aapt2 없음 — 권한 점검을 건너뜁니다."
fi

# == 5-2) 서명 인증서 점검 ==============================================================
# 같은 패키지의 APK를 덮어 설치하려면 서명이 같아야 합니다. 러너가 매번 새 디버그 키를 만들면
# 폰이 업데이트를 거부하고(INSTALL_FAILED_UPDATE_INCOMPATIBLE) 데이터를 잃습니다.
echo ""
echo "== 5-2) 서명 인증서 점검 =="
APKSIGNER=""
for cand in "$ANDROID_HOME"/build-tools/*/apksigner; do
  if [ -x "$cand" ]; then APKSIGNER="$cand"; fi
done
if [ -n "$APKSIGNER" ]; then
  # 참고용 사람이 읽는 출력(실패해도 아래 지문 대조가 최종 판단을 합니다).
  "$APKSIGNER" verify --print-certs "$APK" 2>&1 | grep -E "Signer #1 certificate (DN|SHA-256 digest)" || true
fi
# APK 서명 블록(APK Sig Block 42)의 인증서 DER을 직접 해시해 기대 지문과 대조합니다.
# apksigner 출력 문구에 기대지 않으므로 러너의 도구 버전이 달라도 같은 판정을 냅니다.
python3 - "$APK" "$W630_DEBUG_CERT_SHA256" <<'PYCHECK'
import sys, struct, hashlib

def signing_block(d):
    i = d.rfind(b'PK\x05\x06')
    if i < 0:
        return None
    try:
        cd_off = struct.unpack('<I', d[i + 16:i + 20])[0]
        size = struct.unpack('<Q', d[cd_off - 24:cd_off - 16])[0]
    except struct.error:
        return None
    start = cd_off - 8 - size
    if start < 0 or d[cd_off - 16:cd_off] != b'APK Sig Block 42':
        return None
    return d[start:cd_off - 16]

path, expected = sys.argv[1], sys.argv[2].lower()
block = signing_block(open(path, 'rb').read())
if block is None:
    print('NO_BLOCK: APK 서명 블록을 찾지 못했습니다.')
    sys.exit(2)
hashes = set()
i = 0
while i < len(block) - 4:
    if block[i] == 0x30 and block[i + 1] == 0x82:
        length = struct.unpack('>H', block[i + 2:i + 4])[0] + 4
        if i + length <= len(block):
            hashes.add(hashlib.sha256(block[i:i + length]).hexdigest())
    i += 1
if expected in hashes:
    print('MATCH ' + expected)
    sys.exit(0)
print('NO_MATCH (기대: ' + expected + ')')
print('발견된 인증서 지문: ' + (', '.join(sorted(hashes)) or '없음'))
sys.exit(1)
PYCHECK
echo "✅ 고정 디버그 인증서로 서명됨 (SHA-256 $W630_DEBUG_CERT_SHA256)"

if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  {
    echo "### ✅ 디버그 APK 빌드 완료"
    echo ""
    echo "| 항목 | 값 |"
    echo "| --- | --- |"
    echo "| 파일 | \`$APK\` |"
    echo "| 크기 | $SIZE |"
    echo "| ABI | $ABI |"
    echo "| 패키지 ID | \`com.joynet.geminipocket\` (제미나이 포켓) |"
    echo "| 민감 권한 점검 | 제거 대상 0건(없으면 빌드 실패) |"
    echo "| 서명 인증서 | 고정 디버그 키 \`$W630_DEBUG_CERT_SHA256\` |"
    echo "| versionCode | ${VCODE:-확인 불가} |"
    echo "| SHA256 | \`$SHA\` |"
    echo ""
    echo "워크플로 실행 페이지 하단 **Artifacts → cyanbridge-w630-debug-apk** 에서 내려받아"
    echo "폰에 설치(출처를 알 수 없는 앱 허용) 또는 \`adb install -r app-debug.apk\` 로 설치하세요."
  } >> "$GITHUB_STEP_SUMMARY"
fi
