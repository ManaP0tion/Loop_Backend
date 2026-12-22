#!/usr/bin/env bash
# PM PC(허용된 공인 IP)에서 실행하는 SSH 접근 검증. 하나라도 실패하면 종료 코드 1.
#   bash verify-pm-ssh-client.sh <서버 주소> <PM 개인키 경로>
# 필요: ssh, sftp, nc (macOS·Linux 기본 / Windows는 WSL 또는 Git Bash + nc)
#
# 검사
#   1) 허용: 127.0.0.1:13306 터널 → MySQL 인사 패킷 수신
#   2) 차단: 다른 목적지(127.0.0.1:22) 포워딩 → 아무것도 받지 못함
#   3) 차단: 셸 접속 / 원격 명령 실행
#   4) 차단: SFTP
set -uo pipefail
HOST="${1:?서버 주소}"
KEY="${2:?PM 개인키 경로}"
USER_NAME="pm-analyst"
O=(-i "$KEY" -o BatchMode=yes -o IdentitiesOnly=yes -o ConnectTimeout=10 -o StrictHostKeyChecking=accept-new)
fail=0
CTL="$(mktemp -u /tmp/pm-ssh-ctl.XXXX)"

cleanup() { ssh -S "$CTL" -O exit "$USER_NAME@$HOST" >/dev/null 2>&1 || true; }
trap cleanup EXIT

# 마스터 연결(-N: 세션 없이 인증·포워딩만) - MaxSessions 0 에서도 성공해야 한다
if ! ssh "${O[@]}" -M -S "$CTL" -f -N "$USER_NAME@$HOST"; then
  echo "FAIL 터널 연결 자체 실패 (키·IP·보안그룹 확인)"; exit 1
fi

echo "== 1) 허용: 127.0.0.1:13306 포워딩"
ssh -S "$CTL" -O forward -L 15306:127.0.0.1:13306 "$USER_NAME@$HOST" >/dev/null 2>&1
bytes="$( (nc -w 3 127.0.0.1 15306 </dev/null | head -c 64 | wc -c) 2>/dev/null | tr -d ' ')"
[[ "${bytes:-0}" -gt 0 ]] && echo "PASS MySQL 응답 수신 (${bytes} bytes)" || { echo "FAIL MySQL 응답 없음"; fail=1; }

echo "== 2) 차단: 다른 목적지 127.0.0.1:22"
ssh -S "$CTL" -O forward -L 15022:127.0.0.1:22 "$USER_NAME@$HOST" >/dev/null 2>&1
bytes="$( (nc -w 3 127.0.0.1 15022 </dev/null | head -c 64 | wc -c) 2>/dev/null | tr -d ' ')"
[[ "${bytes:-0}" -eq 0 ]] && echo "PASS 포워딩 거부 (SSH 배너 미수신)" || { echo "FAIL 다른 포트로 포워딩됨"; fail=1; }
cleanup

echo "== 3) 차단: 셸·원격 명령"
if ssh "${O[@]}" -T "$USER_NAME@$HOST" true </dev/null >/dev/null 2>&1; then echo "FAIL 원격 명령 실행됨"; fail=1; else echo "PASS 원격 명령 거부"; fi
if ssh "${O[@]}" -tt "$USER_NAME@$HOST" </dev/null >/dev/null 2>&1; then echo "FAIL 셸 접속됨"; fail=1; else echo "PASS 셸 거부"; fi

echo "== 4) 차단: SFTP"
if echo "ls" | sftp -b - -i "$KEY" -o BatchMode=yes -o IdentitiesOnly=yes -o ConnectTimeout=10 "$USER_NAME@$HOST" >/dev/null 2>&1; then
  echo "FAIL SFTP 접속됨"; fail=1
else
  echo "PASS SFTP 거부"
fi

echo
[[ $fail -eq 0 ]] && { echo "RESULT: PASS"; exit 0; } || { echo "RESULT: FAIL"; exit 1; }
