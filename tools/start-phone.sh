#!/usr/bin/env bash
# 모바일 앱 시연용 휴대전화 에뮬레이터(google_apis API 34)를 만들고 띄운다. 없으면 시스템 이미지를 받는다.
#   --window : 창을 띄운다. 기본은 headless.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
source "$HERE/env.sh"
IMG_ABI=x86_64
case "$(uname -m)" in
    arm64|aarch64) IMG_ABI=arm64-v8a ;;
esac
IMG="system-images;android-34;google_apis;$IMG_ABI"
if ! emulator -list-avds | grep -Fxq "$PHONE_AVD_NAME"; then
    sdkmanager "$IMG"
    printf 'no\n' | avdmanager create avd -n "$PHONE_AVD_NAME" -k "$IMG" -d pixel_6
fi
ARGS=(-avd "$PHONE_AVD_NAME" -port "${PHONE_SERIAL#emulator-}" -no-audio -no-snapshot -gpu auto)
if [ "${1:-}" != "--window" ]; then
    ARGS+=(-no-window)
fi
LOG=${PHONE_EMULATOR_LOG:-/tmp/silverpass-phone.log}
if [ "$(uname -s)" = Linux ] && ! [ -w /dev/kvm ] && ! id -nG | grep -qw kvm; then
    # sg는 명령 문자열을 받으므로 에뮬레이터 인자를 셸용으로 이스케이프한다.
    printf -v EMULATOR_COMMAND '%q ' emulator "${ARGS[@]}"
    nohup sg kvm -c "$EMULATOR_COMMAND" >"$LOG" 2>&1 &
else
    nohup emulator "${ARGS[@]}" >"$LOG" 2>&1 &
fi
EMULATOR_PID=$!
# 에뮬레이터가 종료됐거나 제한 시간 안에 준비되지 않으면 실패 원인을 로그에서 확인한다.
for ((attempt=0; attempt<120; attempt++)); do
    if ! kill -0 "$EMULATOR_PID" 2>/dev/null; then
        printf '에뮬레이터 시작 실패. 로그: %s\n' "$LOG" >&2
        exit 1
    fi
    if [ "$(adb -s "$PHONE_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
        break
    fi
    sleep 2
done
if [ "$attempt" -eq 120 ]; then
    printf '에뮬레이터 부팅 시간 초과. 로그: %s\n' "$LOG" >&2
    exit 1
fi
echo "휴대전화 에뮬레이터 부팅 완료 ($PHONE_SERIAL, 로그: $LOG)"
