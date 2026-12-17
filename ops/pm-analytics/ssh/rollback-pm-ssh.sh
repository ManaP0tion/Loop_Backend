#!/usr/bin/env bash
# PM SSH 계정 제거 (롤백). sudo로 실행한다.
set -euo pipefail
PM_USER="pm-analyst"
CONF_DST="/etc/ssh/sshd_config.d/90-pm-analyst.conf"

[[ $EUID -eq 0 ]] || { echo "sudo로 실행해야 한다"; exit 1; }

# 접속 중인 터널 세션 종료
pkill -u "$PM_USER" 2>/dev/null || true

rm -f "$CONF_DST"
sshd -t
if systemctl is-active --quiet ssh; then systemctl reload ssh
elif systemctl is-active --quiet sshd; then systemctl reload sshd; fi

if id "$PM_USER" >/dev/null 2>&1; then
  userdel --remove "$PM_USER"
fi
echo "PM SSH 계정과 설정을 제거했다. 보안그룹의 PM IP(22번) 규칙도 함께 지운다."
