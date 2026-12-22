#!/usr/bin/env bash
# PM SSH 계정 제거 (롤백). sudo로 실행한다.
#   sudo bash rollback-pm-ssh.sh
# 설정 파일·root 관리 키 파일·(남아 있다면) 홈의 옛 키 파일·사용자를 모두 지운다.
set -euo pipefail
PM_USER="pm-analyst"
CONF_DST="/etc/ssh/sshd_config.d/90-pm-analyst.conf"
KEYS_FILE="/etc/ssh/authorized_keys.d/$PM_USER"

[[ $EUID -eq 0 ]] || { echo "sudo로 실행해야 한다"; exit 1; }

# 키를 먼저 지워 새 접속을 막고, 접속 중인 터널 세션 종료
rm -f "$KEYS_FILE"
pkill -u "$PM_USER" 2>/dev/null || true

rm -f "$CONF_DST"
sshd -t
if systemctl is-active --quiet ssh; then systemctl reload ssh
elif systemctl is-active --quiet sshd; then systemctl reload sshd; fi

if id "$PM_USER" >/dev/null 2>&1; then
  userdel --remove "$PM_USER" 2>/dev/null || userdel "$PM_USER"
fi
# 다른 키가 없으면 빈 디렉터리 정리
rmdir /etc/ssh/authorized_keys.d 2>/dev/null || true
echo "PM SSH 계정과 설정을 제거했다. 보안그룹의 PM IP(22번) 규칙도 함께 지운다."
