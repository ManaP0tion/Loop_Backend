#!/usr/bin/env bash
# 호스트의 127.0.0.1:13306 으로 접속했을 때 MySQL이 보는 "출발지 IP"를 확인한다.
# 이 값이 pm_reader 계정의 host가 된다 (SSH 터널도 같은 경로로 들어온다).
#   bash check-source-ip.sh
# - 같은 mysql 이미지를 클라이언트로 쓴다 (--pull never, 새로 받지 않음), host 네트워크로 실행
# - root 비밀번호는 컨테이너 환경변수에서 읽어 환경변수로만 넘긴다 (화면·명령 인자에 남지 않음)
set -euo pipefail
MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
IMG="$(docker inspect "$MYSQL_CONTAINER" -f '{{.Config.Image}}')"

MYSQL_PWD="$(docker exec "$MYSQL_CONTAINER" printenv MYSQL_ROOT_PASSWORD)" \
docker run --rm --pull never --network host -e MYSQL_PWD "$IMG" \
  mysql -h 127.0.0.1 -P 13306 -uroot --protocol=TCP --table -e \
  "SELECT SUBSTRING_INDEX(host, ':', 1) AS source_ip, CURRENT_USER() AS matched_account
   FROM information_schema.PROCESSLIST WHERE id = CONNECTION_ID();"

echo "참고 - MySQL 네트워크 게이트웨이:"
for net in $(docker inspect "$MYSQL_CONTAINER" -f '{{range $k, $v := .NetworkSettings.Networks}}{{$k}} {{end}}'); do
  docker network inspect "$net" -f '  {{.Name}} gateway={{range .IPAM.Config}}{{.Gateway}}{{end}}'
done
echo "source_ip 를 PM_HOST 로 사용한다 (예: PM_HOST=172.18.0.1)"
