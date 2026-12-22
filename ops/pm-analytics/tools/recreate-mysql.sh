#!/usr/bin/env bash
# MySQL 컨테이너만 새 compose 설정(127.0.0.1:13306 바인딩)으로 재생성한다. ⚠️ 약 10~30초 DB 중단.
#   bash recreate-mysql.sh <dev|prod> <적용할 docker-compose.yml 경로>
#
# - spring·redis·nginx는 건드리지 않는다 (--no-deps), 이미지는 새로 받지 않는다 (--pull never)
# - 데이터는 named volume 그대로 재사용한다 (down/-v 사용 안 함)
# - 배포(git pull + up -d --build) 전에 같은 설정으로 미리 적용해 두면, 이후 배포 때 mysql 설정 해시가 같아 재생성되지 않는다
set -euo pipefail

ENV_NAME="${1:?dev 또는 prod}"
NEW_BASE="${2:?적용할 docker-compose.yml 경로}"
REPO_DIR="${REPO_DIR:-$HOME/Loop_Backend}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
SPRING_CONTAINER="${SPRING_CONTAINER:-loop-spring}"
OVERRIDE="$REPO_DIR/docker-compose.$ENV_NAME.yml"

[[ "$ENV_NAME" == dev || "$ENV_NAME" == prod ]] || { echo "dev|prod 만 허용"; exit 1; }
[[ -f "$NEW_BASE" && -f "$OVERRIDE" ]] || { echo "compose 파일 없음"; exit 1; }

PROJECT="$(docker inspect "$MYSQL_CONTAINER" -f '{{index .Config.Labels "com.docker.compose.project"}}')"
IMG_REF="$(docker inspect "$MYSQL_CONTAINER" -f '{{.Config.Image}}')"
OLD_IMAGE_ID="$(docker inspect "$MYSQL_CONTAINER" -f '{{.Image}}')"
LOCAL_IMAGE_ID="$(docker image inspect "$IMG_REF" -f '{{.Id}}' 2>/dev/null || echo MISSING)"
OLD_VOLUME="$(docker inspect "$MYSQL_CONTAINER" -f '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}')"
SPRING_RESTARTS_BEFORE="$(docker inspect "$SPRING_CONTAINER" -f '{{.RestartCount}}' 2>/dev/null || echo '?')"

echo "project=$PROJECT image=$IMG_REF volume=$OLD_VOLUME"
[[ -n "$PROJECT" ]] || { echo "compose 프로젝트 라벨 없음 - 중단"; exit 1; }
[[ "$OLD_IMAGE_ID" == "$LOCAL_IMAGE_ID" ]] || { echo "실행 중 이미지($OLD_IMAGE_ID)와 로컬 태그 이미지($LOCAL_IMAGE_ID)가 다름 - 중단"; exit 1; }
[[ -n "$OLD_VOLUME" ]] || { echo "/var/lib/mysql 이 named volume이 아님 - 중단"; exit 1; }

# 바뀌는 내용 확인: 현재 저장소 파일과 적용할 파일의 차이 (mysql ports 추가만 있어야 한다)
echo "----- diff (현재 저장소 → 적용할 파일)"
diff -u "$REPO_DIR/docker-compose.yml" "$NEW_BASE" || true
echo "----- 적용될 mysql 설정 (ports/volumes)"
docker compose -p "$PROJECT" --project-directory "$REPO_DIR" -f "$NEW_BASE" -f "$OVERRIDE" --profile prod config mysql \
  | sed -n '/^    ports:/,/^    [a-z_]*:$/p;/^    volumes:/,/^    [a-z_]*:$/p' | grep -vE 'PASSWORD' || true

read -r -p "MySQL을 재생성합니다 (약 10~30초 DB 중단). 진행하려면 yes 입력: " ans
[[ "$ans" == yes ]] || { echo "취소"; exit 1; }

START=$(date +%s)
echo "재생성 시작: $(date '+%F %T')"
docker compose -p "$PROJECT" --project-directory "$REPO_DIR" -f "$NEW_BASE" -f "$OVERRIDE" --profile prod \
  up -d --no-deps --pull never --wait --wait-timeout 180 mysql
END=$(date +%s)

NEW_IMAGE_ID="$(docker inspect "$MYSQL_CONTAINER" -f '{{.Image}}')"
NEW_VOLUME="$(docker inspect "$MYSQL_CONTAINER" -f '{{range .Mounts}}{{if eq .Destination "/var/lib/mysql"}}{{.Name}}{{end}}{{end}}')"
echo "----- 결과"
echo "소요: $((END - START))초 / health=$(docker inspect "$MYSQL_CONTAINER" -f '{{.State.Health.Status}}')"
echo "이미지 동일: $([[ "$NEW_IMAGE_ID" == "$OLD_IMAGE_ID" ]] && echo YES || echo "NO ($NEW_IMAGE_ID)")"
echo "볼륨 동일  : $([[ "$NEW_VOLUME" == "$OLD_VOLUME" ]] && echo YES || echo "NO ($NEW_VOLUME)")"
echo "포트       : $(docker port "$MYSQL_CONTAINER")"
echo "spring 재시작 횟수: $SPRING_RESTARTS_BEFORE → $(docker inspect "$SPRING_CONTAINER" -f '{{.RestartCount}}' 2>/dev/null)"
echo "다음: bash $(dirname "$0")/smoke-check.sh <API 주소>"
