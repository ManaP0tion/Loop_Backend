#!/usr/bin/env bash
# PM 분석 환경 설치 전 서버 점검 (읽기 전용 - 아무것도 바꾸지 않는다)
# 사용: cd ~/Loop_Backend && bash ops/pm-analytics/precheck/00-precheck.sh 2>&1 | tee ~/precheck-$(date +%Y%m%d-%H%M).txt
# 출력에 비밀번호·키는 포함되지 않는다.
set -u

MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
section() { printf '\n===== %s =====\n' "$1"; }

section "OS / 메모리 / 디스크 (백업 공간 확인)"
. /etc/os-release && echo "$PRETTY_NAME"
free -h
df -h / /var/lib/docker 2>/dev/null | sort -u

section "Docker Engine / Compose 버전"
echo "engine: $(docker version --format '{{.Server.Version}}')   (28.0 이상 권장: localhost 바인딩 포트의 LAN 직접 접근 차단 포함)"
docker compose version
docker compose up --help 2>/dev/null | grep -qE -- '--pull' && echo "compose up --pull: 지원" || echo "compose up --pull: 미지원 → compose 업그레이드 필요"
docker compose up --help 2>/dev/null | grep -qE -- '--wait' && echo "compose up --wait: 지원" || echo "compose up --wait: 미지원"
echo "userland-proxy: $(docker info --format '{{json .}}' 2>/dev/null | grep -o '"userland-proxy[^,]*' || echo '(daemon 기본값 사용 = true)')"
cat /etc/docker/daemon.json 2>/dev/null || echo "(daemon.json 없음)"
echo "route_localnet: $(sysctl -n net.ipv4.conf.all.route_localnet 2>/dev/null)  (0 이어야 함)"

section "실행 중인 컨테이너"
docker ps --format '{{.Names}}\t{{.Image}}\t{{.Status}}\t{{.Ports}}'

section "MySQL 컨테이너 - compose 프로젝트·설정 파일"
docker inspect "$MYSQL_CONTAINER" -f 'project={{index .Config.Labels "com.docker.compose.project"}}
workdir={{index .Config.Labels "com.docker.compose.project.working_dir"}}
config_files={{index .Config.Labels "com.docker.compose.project.config_files"}}
config_hash={{index .Config.Labels "com.docker.compose.config-hash"}}
started={{.State.StartedAt}} restart_policy={{.HostConfig.RestartPolicy.Name}} health={{if .State.Health}}{{.State.Health.Status}}{{end}}'

section "MySQL 이미지 - 컨테이너가 쓰는 이미지 ID vs 로컬 태그 이미지 ID (같아야 재생성 시 버전이 그대로)"
IMG_REF="$(docker inspect "$MYSQL_CONTAINER" -f '{{.Config.Image}}')"
RUNNING_ID="$(docker inspect "$MYSQL_CONTAINER" -f '{{.Image}}')"
LOCAL_ID="$(docker image inspect "$IMG_REF" -f '{{.Id}}' 2>/dev/null || echo 'MISSING')"
echo "image ref : $IMG_REF"
echo "running id: $RUNNING_ID"
echo "local id  : $LOCAL_ID"
[[ "$RUNNING_ID" == "$LOCAL_ID" ]] && echo "RESULT: SAME" || echo "RESULT: DIFFERENT → 진행 중단, 공유"
docker exec "$MYSQL_CONTAINER" mysql --version

section "MySQL 데이터 볼륨 마운트 (named volume → /var/lib/mysql 이어야 함)"
docker inspect "$MYSQL_CONTAINER" -f '{{range .Mounts}}{{.Type}} name={{.Name}} src={{.Source}} -> {{.Destination}}{{println}}{{end}}'

section "MySQL 네트워크 / 게이트웨이 (pm_reader 접속 출발지 후보)"
for net in $(docker inspect "$MYSQL_CONTAINER" -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}'); do
  docker network inspect "$net" -f 'network={{.Name}} subnet={{range .IPAM.Config}}{{.Subnet}}{{end}} gateway={{range .IPAM.Config}}{{.Gateway}}{{end}}'
done

section "MySQL 현재 포트 바인딩 (적용 전: 비어 있음 / 적용 후: 127.0.0.1:13306)"
docker port "$MYSQL_CONTAINER" || true
ss -ltn | grep -E ':13306\b' || echo "13306 listen 없음"

section "sshd 주요 설정"
sudo sshd -T 2>/dev/null | grep -iE '^(port|passwordauthentication|pubkeyauthentication|kbdinteractiveauthentication|allowtcpforwarding|permitopen|allowusers|allowgroups|denyusers|denygroups|permitrootlogin|authenticationmethods|usepam) ' || echo "sshd -T 실패 (sudo 필요)"
sudo grep -nE '^\s*(Include|Match)' /etc/ssh/sshd_config || true
sudo ls -l /etc/ssh/sshd_config.d/ 2>/dev/null || echo "(sshd_config.d 없음)"
echo "ssh.service=$(systemctl is-active ssh 2>/dev/null) ssh.socket=$(systemctl is-active ssh.socket 2>/dev/null)"

section "방화벽 / pm-analyst 존재 여부"
sudo ufw status 2>/dev/null | head -5 || echo "ufw 없음"
id pm-analyst 2>&1 || true

echo
echo "다음: APP_DB=<앱DB> bash ops/pm-analytics/tools/mysql-root.sh \"\$APP_DB\" < ops/pm-analytics/precheck/00-precheck.sql"
