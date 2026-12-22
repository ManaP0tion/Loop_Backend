#!/usr/bin/env bash
# 기존 설치 환경(스키마·DB 전체 권한)을 최소 권한으로 전환한다. MySQL 재시작·재생성 없음, 서비스 영향 없음.
#   APP_DB=<앱DB> PM_HOST=<출발지 IP> bash migrate-least-privilege.sh
# 사전: sql/render.sh 로 ~/pm-analytics-sql/ 생성 (같은 APP_DB·PM_HOST)
#
# 순서 (좁은 권한 먼저 → 넓은 권한 회수)
#   1) 02a: analytics_definer 컬럼 단위 권한 부여
#   2) 03a: pm_reader View 26개 개별 권한 부여
#   3) 부여 결과 확인 - 부족하면 회수하지 않고 중단
#   4) 05: 넓은 권한 회수
#   5) verify-least-privilege.sh - 실패하면 95로 넓은 권한 자동 복구 후 종료 코드 1
# 계정·비밀번호·View·salt는 바꾸지 않는다.
set -uo pipefail
: "${APP_DB:?APP_DB 를 지정해야 한다}"
: "${PM_HOST:?PM_HOST 를 지정해야 한다}"
HERE="$(cd "$(dirname "$0")" && pwd)"
SQL_DIR="${SQL_DIR:-$HOME/pm-analytics-sql}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
export MYSQL_CONTAINER APP_DB PM_HOST

for f in 02a-definer-grants.sql 03a-pm-reader-grants.sql 05-revoke-broad-grants.sql 95-restore-broad-grants.sql; do
  [[ -f "$SQL_DIR/$f" ]] || { echo "$SQL_DIR/$f 없음 - sql/render.sh 를 먼저 실행"; exit 1; }
  grep -q "$PM_HOST\|$APP_DB" "$SQL_DIR/$f" || { echo "$f 가 다른 APP_DB/PM_HOST 로 만들어진 것 같다 - 다시 render"; exit 1; }
done
run_sql() { bash "$HERE/mysql-root.sh" < "$SQL_DIR/$1"; }
q() {
  docker exec -i "$MYSQL_CONTAINER" sh -c \
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot -N -B -e "$1"' sh "$1"
}

echo "== 0) 변경 전 권한"
q "SHOW GRANTS FOR 'pm_reader'@'$PM_HOST'" || { echo "pm_reader@$PM_HOST 없음 - PM_HOST 확인"; exit 1; }
q "SHOW GRANTS FOR 'analytics_definer'@'localhost'"

echo "== 1~2) 좁은 권한 부여"
run_sql 02a-definer-grants.sql || { echo "02a 실패 - 넓은 권한은 그대로, 변경 없음으로 간주하고 중단"; exit 1; }
run_sql 03a-pm-reader-grants.sql || { echo "03a 실패 - 넓은 권한은 그대로, 중단"; exit 1; }

echo "== 3) 부여 확인"
pm_cnt="$(q "SELECT COUNT(*) FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE='''pm_reader''@''$PM_HOST''' AND TABLE_SCHEMA='loop_analytics' AND PRIVILEGE_TYPE='SELECT'")"
view_cnt="$(q "SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA='loop_analytics'")"
def_cnt="$(q "SELECT COUNT(*) FROM information_schema.COLUMN_PRIVILEGES WHERE GRANTEE='''analytics_definer''@''localhost'''")"
echo "pm View 권한=$pm_cnt / View=$view_cnt / definer 컬럼 권한=$def_cnt"
[[ "$pm_cnt" == "$view_cnt" && "$view_cnt" == 26 && "$def_cnt" -gt 0 ]] \
  || { echo "좁은 권한이 부족하다 - 넓은 권한을 회수하지 않고 중단"; exit 1; }

echo "== 4) 넓은 권한 회수"
run_sql 05-revoke-broad-grants.sql || { echo "회수 중 오류 - 넓은 권한 복구"; run_sql 95-restore-broad-grants.sql; exit 1; }

echo "== 5) 검증"
if bash "$HERE/verify-least-privilege.sh"; then
  echo "마이그레이션 완료"
else
  echo "검증 실패 - 넓은 권한을 복구한다 (PM 사용에는 영향 없음)"
  run_sql 95-restore-broad-grants.sql
  exit 1
fi
