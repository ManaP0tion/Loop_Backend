#!/usr/bin/env bash
# MySQL 재생성 전 전체 백업 (온라인, 서비스 중단 없음 - InnoDB --single-transaction)
#   bash backup-mysql.sh            → ~/db-backups/mysql-all-<시각>.sql.gz
# 비밀번호는 컨테이너 환경변수에서 읽는다. 백업 파일에는 개인정보가 들어 있으므로 권한 600, 외부 반출 금지.
set -euo pipefail
MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
DIR="${BACKUP_DIR:-$HOME/db-backups}"
TS="$(date +%Y%m%d-%H%M%S)"
OUT="$DIR/mysql-all-$TS.sql.gz"

umask 077
mkdir -p "$DIR"
echo "백업 시작 → $OUT"
docker exec "$MYSQL_CONTAINER" sh -c \
  'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysqldump -uroot --all-databases --single-transaction --quick \
     --routines --triggers --events --set-gtid-purged=OFF --default-character-set=utf8mb4' \
  | gzip -c > "$OUT"

# 검증: 파일 끝에 "Dump completed" 가 있어야 정상
if gzip -dc "$OUT" | tail -n 1 | grep -q 'Dump completed'; then
  echo "백업 정상: $(du -h "$OUT" | cut -f1)"
else
  echo "백업 이상 - 파일 끝에 Dump completed 없음. 재생성 진행 금지"; exit 1
fi
ls -l "$OUT"
