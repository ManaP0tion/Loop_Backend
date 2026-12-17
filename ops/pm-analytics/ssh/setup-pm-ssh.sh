#!/usr/bin/env bash
# PM 전용 SSH 터널 계정 생성. sudo로 실행한다.
#   sudo bash setup-pm-ssh.sh <PM 공개키 파일> <PM 공인 IP>
# - 셸 없음(nologin), 비밀번호 로그인 불가, 127.0.0.1:13306 포워딩만 허용, 지정 IP에서만 키 사용 가능
# - authorized_keys는 root 소유로 두어 PM 계정이 스스로 바꿀 수 없게 한다
# - 기존 사용자·키·sshd 설정은 건드리지 않는다 (sshd_config.d 에 파일 1개 추가 + reload)
set -euo pipefail

PM_USER="pm-analyst"
KEY_FILE="${1:?PM 공개키 파일 경로}"
PM_IP="${2:?PM 공인 IP}"
HERE="$(cd "$(dirname "$0")" && pwd)"
CONF_SRC="$HERE/90-pm-analyst.conf"
CONF_DST="/etc/ssh/sshd_config.d/90-pm-analyst.conf"

[[ $EUID -eq 0 ]] || { echo "sudo로 실행해야 한다"; exit 1; }
[[ -f "$KEY_FILE" ]] || { echo "공개키 파일 없음: $KEY_FILE"; exit 1; }
[[ "$PM_IP" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "IP 형식이 아니다: $PM_IP"; exit 1; }
PUBKEY="$(tr -d '\r' < "$KEY_FILE" | head -n1)"
[[ "$PUBKEY" =~ ^(ssh-ed25519|ecdsa-sha2-nistp(256|384|521)|ssh-rsa)\  ]] || { echo "공개키 형식이 아니다 (개인키를 넣지 않았는지 확인)"; exit 1; }
grep -q '^Include /etc/ssh/sshd_config.d/\*.conf' /etc/ssh/sshd_config \
  || { echo "sshd_config에 sshd_config.d Include가 없다 - 수동 적용 필요"; exit 1; }

# 1) 사용자 (이미 있으면 건너뜀)
if ! id "$PM_USER" >/dev/null 2>&1; then
  useradd --create-home --shell /usr/sbin/nologin --comment "PM analytics tunnel" "$PM_USER"
fi
# docker·sudo 등 권한 그룹에 들어가 있지 않은지 확인
if id -nG "$PM_USER" | grep -qwE 'sudo|admin|wheel|docker|adm'; then
  echo "경고: $PM_USER 가 권한 그룹에 속해 있다: $(id -nG "$PM_USER")"; exit 1
fi

# 2) authorized_keys (root 소유, PM 수정 불가)
HOME_DIR="$(getent passwd "$PM_USER" | cut -d: -f6)"
install -d -o root -g root -m 755 "$HOME_DIR/.ssh"
sed -e "s|__PM_PUBLIC_IP__|$PM_IP|" -e "s|__PM_PUBLIC_KEY__|$PUBKEY|" \
  "$HERE/authorized_keys.template" > "$HOME_DIR/.ssh/authorized_keys"
chown root:root "$HOME_DIR/.ssh/authorized_keys"
chmod 644 "$HOME_DIR/.ssh/authorized_keys"

# 3) sshd 설정 추가 → 문법 검사 실패하면 되돌리고 중단
install -o root -g root -m 644 "$CONF_SRC" "$CONF_DST"
if ! sshd -t; then
  rm -f "$CONF_DST"
  echo "sshd 설정 검사 실패 - 추가한 설정을 지웠다. reload 하지 않았다."; exit 1
fi

# 4) 적용 (reload는 기존 접속을 끊지 않는다)
#    Ubuntu 24.04 소켓 활성화(ssh.socket)만 켜져 있으면 접속마다 설정을 새로 읽으므로 reload가 필요 없다
if systemctl is-active --quiet ssh; then
  systemctl reload ssh
elif systemctl is-active --quiet sshd; then
  systemctl reload sshd
else
  echo "ssh 서비스가 소켓 활성화 방식 - 다음 접속부터 새 설정이 적용된다"
fi
echo "완료. 확인: sudo sshd -T -C user=$PM_USER,host=x,addr=$PM_IP | grep -iE 'permitopen|allowtcpforwarding|forcecommand|permittty'"
