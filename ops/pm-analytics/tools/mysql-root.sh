#!/usr/bin/env bash
# MySQL 컨테이너 안에서 root로 SQL을 실행한다. 비밀번호는 컨테이너 환경변수에서 바로 읽어 화면·명령 인자에 남기지 않는다.
#   bash mysql-root.sh [DB이름] < file.sql
#   bash mysql-root.sh [DB이름]            (대화형이 아니라 stdin 입력용)
set -euo pipefail
MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
docker exec -i "$MYSQL_CONTAINER" sh -c \
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 --table "$@"' sh "$@"
