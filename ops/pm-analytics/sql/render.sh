#!/usr/bin/env bash
# SQL 파일의 자리표시자를 서버 값으로 바꿔 ~/pm-analytics-sql/ 에 만든다 (비밀값 없음).
#   APP_DB=<앱 DB 이름> PM_HOST=<check-source-ip.sh 결과 IP> bash render.sh
# - APP_DB: 서버 .env 의 MYSQL_DATABASE 값 (파일 전체를 출력하지 말고 값만 확인해서 넣는다)
# 실행은 tools/mysql-root.sh 로:  bash ../tools/mysql-root.sh < ~/pm-analytics-sql/01-schemas-and-definer.sql
set -euo pipefail

: "${APP_DB:?APP_DB 를 지정해야 한다}"
: "${PM_HOST:?PM_HOST 를 지정해야 한다 (tools/check-source-ip.sh 결과)}"
[[ "$APP_DB" =~ ^[A-Za-z0-9_]+$ ]] || { echo "APP_DB 형식 오류"; exit 1; }
[[ "$PM_HOST" =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "PM_HOST 는 IP 하나여야 한다 (예: 172.18.0.1)"; exit 1; }

HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="${OUT_DIR:-$HOME/pm-analytics-sql}"
mkdir -p "$OUT"

for f in 01-schemas-and-definer.sql 02-views.sql 02a-definer-grants.sql 03-pm-reader.sql 03a-pm-reader-grants.sql \
         04-verify-as-pm.sql 05-revoke-broad-grants.sql 07-concert-schedules-cleanup.sql 08-concert-schedules-compare.sql \
         95-restore-broad-grants.sql 96-concert-schedules-restore.sql 99-rollback.sql; do
  sed -e "s/__APP_DB__/$APP_DB/g" -e "s/__PM_HOST__/$PM_HOST/g" "$HERE/$f" > "$OUT/$f"
done
if grep -l '__[A-Z_]*__' "$OUT"/*.sql; then echo "치환되지 않은 자리표시자가 있다"; exit 1; fi
ls -1 "$OUT"
