#!/usr/bin/env bash
# PM 전용 SSH 터널 계정 생성·갱신. sudo로 실행한다.
#   신규 설치 / 키·IP 교체:  sudo bash setup-pm-ssh.sh <PM 공개키 파일> <PM 공인 IP>
#   기존 설치 마이그레이션:  sudo bash setup-pm-ssh.sh --migrate
#     → 홈(~/.ssh/authorized_keys)에 있던 키 줄(IP 제한·permitopen 포함)을 그대로 root 관리 경로로 옮긴다
#
# - 셸·명령·SFTP 없음(MaxSessions 0, nologin), 비밀번호 로그인 불가, 127.0.0.1:13306 포워딩만, 지정 IP에서만 키 사용
# - 키 파일: /etc/ssh/authorized_keys.d/pm-analyst (root:root 644, 디렉터리 755) - PM 계정이 바꿀 수 없다
# - 기존 사용자·키·sshd 설정은 건드리지 않는다 (sshd_config.d 에 파일 1개 + 키 파일 1개, reload)
# 순서: 새 키 파일 작성 → 설정 설치 → sshd -t → reload → (성공 시) 홈의 옛 키 파일 삭제
set -euo pipefail

PM_USER="pm-analyst"
HERE="$(cd "$(dirname "$0")" && pwd)"
CONF_SRC="$HERE/90-pm-analyst.conf"
CONF_DST="/etc/ssh/sshd_config.d/90-pm-analyst.conf"
KEYS_DIR="/etc/ssh/authorized_keys.d"
KEYS_FILE="$KEYS_DIR/$PM_USER"

[[ $EUID -eq 0 ]] || { echo "sudo로 실행해야 한다"; exit 1; }
grep -q '^Include /etc/ssh/sshd_config.d/\*.conf' /etc/ssh/sshd_config \
  || { echo "sshd_config에 sshd_config.d Include가 없다 - 수동 적용 필요"; exit 1; }
[[ -x /usr/sbin/nologin ]] || { echo "/usr/sbin/nologin 없음"; exit 1; }

# ---- 키 줄 만들기 ----
if [[ "${1:-}" == "--migrate" ]]; then
  HOME_DIR="$(getent passwd "$PM_USER" | cut -d: -f6)" || { echo "$PM_USER 없음 - 신규 설치로 실행"; exit 1; }
  OLD="$HOME_DIR/.ssh/authorized_keys"
  if [[ -f "$OLD" ]]; then
    KEY_LINE="$(grep -vE '^\s*(#|$)' "$OLD" | head -n1)"
  elif [[ -f "$KEYS_FILE" ]]; then
    echo "이미 이전 완료 상태 ($KEYS_FILE 존재) - 설정만 다시 적용"; KEY_LINE="$(head -n1 "$KEYS_FILE")"
  else
    echo "옛 키 파일($OLD)도 새 키 파일도 없다"; exit 1
  fi
else
  KEY_FILE="${1:?PM 공개키 파일 경로 (또는 --migrate)}"
  PM_IP="${2:?PM 공인 IP}"
  [[ -f "$KEY_FILE" ]] || { echo "공개키 파일 없음: $KEY_FILE"; exit 1; }
  [[ "$PM_IP" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "IP 형식이 아니다: $PM_IP"; exit 1; }
  PUBKEY="$(tr -d '\r' < "$KEY_FILE" | head -n1)"
  [[ "$PUBKEY" =~ ^(ssh-ed25519|ecdsa-sha2-nistp(256|384|521)|ssh-rsa)\  ]] || { echo "공개키 형식이 아니다 (개인키를 넣지 않았는지 확인)"; exit 1; }
  KEY_LINE="$(sed -e "s|__PM_PUBLIC_IP__|$PM_IP|" -e "s|__PM_PUBLIC_KEY__|$PUBKEY|" "$HERE/authorized_keys.template")"
fi
# 키 줄에 제한 옵션이 모두 있는지 확인 (옮기는 과정에서 IP 제한·PermitOpen이 빠지지 않게)
for opt in 'restrict' 'port-forwarding' 'permitopen="127.0.0.1:13306"' 'from="'; do
  [[ "$KEY_LINE" == *"$opt"* ]] || { echo "키 줄에 $opt 가 없다 - 중단"; exit 1; }
done

# ---- 1) 사용자 ----
if ! id "$PM_USER" >/dev/null 2>&1; then
  useradd --create-home --shell /usr/sbin/nologin --comment "PM analytics tunnel" "$PM_USER"
fi
if id -nG "$PM_USER" | grep -qwE 'sudo|admin|wheel|docker|adm|lxd'; then
  echo "경고: $PM_USER 가 권한 그룹에 속해 있다: $(id -nG "$PM_USER")"; exit 1
fi

# ---- 2) 키 파일 (root 관리 경로) ----
install -d -o root -g root -m 755 "$KEYS_DIR"
TMP="$(mktemp "$KEYS_DIR/.${PM_USER}.XXXX")"
printf '%s\n' "$KEY_LINE" > "$TMP"
chown root:root "$TMP"; chmod 644 "$TMP"
mv -f "$TMP" "$KEYS_FILE"

# ---- 3) sshd 설정 → 문법 검사 실패하면 이전 설정으로 되돌리고 중단 ----
BACKUP=""
[[ -f "$CONF_DST" ]] && { BACKUP="$(mktemp)"; cp -p "$CONF_DST" "$BACKUP"; }
install -o root -g root -m 644 "$CONF_SRC" "$CONF_DST"
if ! sshd -t; then
  if [[ -n "$BACKUP" ]]; then cp -p "$BACKUP" "$CONF_DST"; else rm -f "$CONF_DST"; fi
  echo "sshd 설정 검사 실패 - 이전 설정으로 되돌렸다. reload 하지 않았다."; exit 1
fi
[[ -n "$BACKUP" ]] && rm -f "$BACKUP"

# ---- 4) 적용 (reload는 기존 접속을 끊지 않는다) ----
if systemctl is-active --quiet ssh; then
  systemctl reload ssh
elif systemctl is-active --quiet sshd; then
  systemctl reload sshd
else
  echo "ssh 서비스가 소켓 활성화 방식 - 다음 접속부터 새 설정이 적용된다"
fi

# ---- 5) 실제 적용값 확인 후 홈의 옛 키 파일 삭제 ----
EFFECTIVE="$(sshd -T -C "user=$PM_USER,host=x,addr=127.0.0.1" | grep -iE '^authorizedkeysfile ')"
if [[ "$EFFECTIVE" == "authorizedkeysfile $KEYS_DIR/%u" ]]; then
  HOME_DIR="$(getent passwd "$PM_USER" | cut -d: -f6)"
  rm -f "$HOME_DIR/.ssh/authorized_keys"
  rmdir "$HOME_DIR/.ssh" 2>/dev/null || true
else
  echo "경고: 적용된 AuthorizedKeysFile 이 예상과 다르다: $EFFECTIVE (옛 키 파일은 남겨 둠)"; exit 1
fi
echo "완료. 검증: sudo bash $HERE/verify-pm-ssh-server.sh <PM 공인 IP>"
