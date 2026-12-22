#!/usr/bin/env bash
# 서버 쪽 PM SSH 설정 검증 (읽기 전용). 하나라도 실패하면 종료 코드 1.
#   sudo bash verify-pm-ssh-server.sh <PM 공인 IP>
set -uo pipefail
PM_USER="pm-analyst"
PM_IP="${1:?PM 공인 IP}"
KEYS_DIR="/etc/ssh/authorized_keys.d"
KEYS_FILE="$KEYS_DIR/$PM_USER"
[[ $EUID -eq 0 ]] || { echo "sudo로 실행해야 한다"; exit 1; }

fail=0
check() { if [[ "$2" == "$3" ]]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (기대 [$2], 실제 [$3])"; fail=1; fi; }
eff() { sshd -T -C "user=$1,host=x,addr=$2" 2>/dev/null | grep -iE "^$3 " | cut -d' ' -f2-; }

echo "== sshd 문법"
sshd -t && echo "PASS sshd -t" || { echo "FAIL sshd -t"; fail=1; }

echo "== pm-analyst 적용값 (PM IP 기준)"
check "AuthorizedKeysFile"   "$KEYS_DIR/%u"        "$(eff "$PM_USER" "$PM_IP" authorizedkeysfile)"
check "MaxSessions"          "0"                   "$(eff "$PM_USER" "$PM_IP" maxsessions)"
check "AllowTcpForwarding"   "local"               "$(eff "$PM_USER" "$PM_IP" allowtcpforwarding)"
check "PermitOpen"           "127.0.0.1:13306"     "$(eff "$PM_USER" "$PM_IP" permitopen)"
check "PermitTTY"            "no"                  "$(eff "$PM_USER" "$PM_IP" permittty)"
check "PasswordAuthentication" "no"                "$(eff "$PM_USER" "$PM_IP" passwordauthentication)"
check "AuthenticationMethods" "publickey"          "$(eff "$PM_USER" "$PM_IP" authenticationmethods)"
check "ForceCommand"         "/usr/sbin/nologin"   "$(eff "$PM_USER" "$PM_IP" forcecommand)"
check "X11Forwarding"        "no"                  "$(eff "$PM_USER" "$PM_IP" x11forwarding)"
check "AllowAgentForwarding" "no"                  "$(eff "$PM_USER" "$PM_IP" allowagentforwarding)"
check "PermitTunnel"         "no"                  "$(eff "$PM_USER" "$PM_IP" permittunnel)"

echo "== 다른 사용자에게 번지지 않았는지 (Match all)"
OTHER="${SUDO_USER:-root}"
[[ "$(eff "$OTHER" 1.2.3.4 maxsessions)" != "0" ]] && echo "PASS $OTHER MaxSessions ≠ 0" || { echo "FAIL $OTHER 도 MaxSessions 0"; fail=1; }
[[ "$(eff "$OTHER" 1.2.3.4 authorizedkeysfile)" != "$KEYS_DIR/%u" ]] && echo "PASS $OTHER AuthorizedKeysFile 기본값 유지" \
  || { echo "FAIL $OTHER 의 AuthorizedKeysFile 이 바뀜 - 관리자 로그인 불가 위험"; fail=1; }

echo "== 키 파일"
check "키 파일 소유자·권한"   "root:root 644" "$(stat -c '%U:%G %a' "$KEYS_FILE" 2>/dev/null)"
check "키 디렉터리 소유자·권한" "root:root 755" "$(stat -c '%U:%G %a' "$KEYS_DIR" 2>/dev/null)"
check "키 줄 수"              "1"             "$(grep -cvE '^\s*(#|$)' "$KEYS_FILE" 2>/dev/null)"
line="$(grep -vE '^\s*(#|$)' "$KEYS_FILE" 2>/dev/null | head -n1)"
for opt in 'restrict' 'port-forwarding' 'permitopen="127.0.0.1:13306"' "from=\"$PM_IP\""; do
  [[ "$line" == *"$opt"* ]] && echo "PASS 키 옵션 $opt" || { echo "FAIL 키 옵션 $opt 없음"; fail=1; }
done
HOME_DIR="$(getent passwd "$PM_USER" | cut -d: -f6)"
[[ ! -e "$HOME_DIR/.ssh/authorized_keys" ]] && echo "PASS 홈의 옛 authorized_keys 없음" || { echo "FAIL 홈에 authorized_keys 남아 있음"; fail=1; }

echo "== 계정"
check "로그인 셸" "/usr/sbin/nologin" "$(getent passwd "$PM_USER" | cut -d: -f7)"
id -nG "$PM_USER" | grep -qwE 'sudo|admin|wheel|docker|adm|lxd' && { echo "FAIL 권한 그룹 소속: $(id -nG "$PM_USER")"; fail=1; } || echo "PASS 권한 그룹 없음 ($(id -nG "$PM_USER"))"

echo "== 포트 (127.0.0.1:13306만)"
ss -ltn | grep -E ':13306\b' | awk '{print $4}' | grep -vqE '^127\.0\.0\.1:13306$' && { echo "FAIL 13306이 127.0.0.1 외에도 열림"; fail=1; } || echo "PASS 13306 = 127.0.0.1 전용"

echo
[[ $fail -eq 0 ]] && { echo "RESULT: PASS"; exit 0; } || { echo "RESULT: FAIL"; exit 1; }
