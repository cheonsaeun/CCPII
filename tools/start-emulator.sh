#!/usr/bin/env bash
# Pleos Connect 에뮬레이터를 cold boot로 띄우고 부팅 완료까지 기다린다.
#   --window : 창을 띄운다(데스크톱). 기본은 headless(-no-window).
# 반드시 cold boot: quick boot(snapshot)로 뜨면 VHAL(차량 속성)이 동작하지 않는다.
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
source "$HERE/env.sh"
if ! emulator -list-avds | grep -Fxq "$PLEOS_AVD_NAME"; then
    printf 'Pleos AVD를 찾을 수 없습니다: %s\n' "$PLEOS_AVD_NAME" >&2
    exit 1
fi
ARGS=(-avd "$PLEOS_AVD_NAME" -port "${PLEOS_SERIAL#emulator-}" -no-audio -no-snapshot -gpu auto)
if [ "${1:-}" != "--window" ]; then
    ARGS+=(-no-window)
fi
LOG=${EMULATOR_LOG:-/tmp/pleos-emulator.log}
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
    if [ "$(adb -s "$PLEOS_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; then
        break
    fi
    sleep 2
done
if [ "$attempt" -eq 120 ]; then
    printf '에뮬레이터 부팅 시간 초과. 로그: %s\n' "$LOG" >&2
    exit 1
fi
adb -s "$PLEOS_SERIAL" forward tcp:8088 tcp:8088 >/dev/null
echo "부팅 완료 (로그: $LOG). Virtual Console: http://127.0.0.1:8088/"
