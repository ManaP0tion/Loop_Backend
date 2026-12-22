#!/usr/bin/env bash
# 최소 권한 상태 검증 (읽기 전용). 하나라도 실패하면 종료 코드 1.
#   APP_DB=<앱DB> PM_HOST=<출발지 IP> bash verify-least-privilege.sh
# 검사 항목
#   1) loop_analytics View 26개 존재
#   2) pm_reader: 전역·스키마 권한 없음, View 26개에만 개별 SELECT (그 외 테이블 권한 없음)
#   3) analytics_definer: 계정 잠금, 전역·스키마·테이블 단위 권한 없음, 컬럼 단위 권한만, 금지 컬럼 권한 없음
#   4) View 26개 실제 조회 성공 (SQL SECURITY DEFINER → 컬럼 권한만으로 동작하는지)
set -uo pipefail
: "${APP_DB:?APP_DB 를 지정해야 한다}"
: "${PM_HOST:?PM_HOST 를 지정해야 한다}"
MYSQL_CONTAINER="${MYSQL_CONTAINER:-loop-mysql}"
EXPECTED_VIEWS=26

q() {  # root로 쿼리 1개 실행, 결과만(헤더 없이) 출력
  docker exec -i "$MYSQL_CONTAINER" sh -c \
    'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -uroot --default-character-set=utf8mb4 -N -B -e "$1"' sh "$1"
}
fail=0
check() {  # check <설명> <기대값> <실제값>
  if [[ "$2" == "$3" ]]; then echo "PASS $1 ($3)"; else echo "FAIL $1 (기대 $2, 실제 $3)"; fail=1; fi
}

PM="'pm_reader'@'$PM_HOST'"
DEF="'analytics_definer'@'localhost'"
PM_G="'''pm_reader''@''$PM_HOST'''"
DEF_G="'''analytics_definer''@''localhost'''"

echo "== 1) View"
check "loop_analytics View 수" "$EXPECTED_VIEWS" \
  "$(q "SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA='loop_analytics'")"

echo "== 2) pm_reader"
check "pm_reader 계정 존재" "1" "$(q "SELECT COUNT(*) FROM mysql.user WHERE user='pm_reader' AND host='$PM_HOST'")"
check "전역 권한(USAGE 제외) 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.USER_PRIVILEGES WHERE GRANTEE=$PM_G AND PRIVILEGE_TYPE<>'USAGE'")"
check "스키마 단위 권한 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.SCHEMA_PRIVILEGES WHERE GRANTEE=$PM_G")"
check "View 개별 SELECT 권한 수" "$EXPECTED_VIEWS" \
  "$(q "SELECT COUNT(*) FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE=$PM_G AND TABLE_SCHEMA='loop_analytics' AND PRIVILEGE_TYPE='SELECT'")"
check "권한이 없는 View 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.VIEWS v WHERE v.TABLE_SCHEMA='loop_analytics' AND NOT EXISTS (SELECT 1 FROM information_schema.TABLE_PRIVILEGES p WHERE p.GRANTEE=$PM_G AND p.TABLE_SCHEMA=v.TABLE_SCHEMA AND p.TABLE_NAME=v.TABLE_NAME AND p.PRIVILEGE_TYPE='SELECT')")"
check "View 외 테이블 권한·SELECT 외 권한 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.TABLE_PRIVILEGES p WHERE p.GRANTEE=$PM_G AND (p.PRIVILEGE_TYPE<>'SELECT' OR p.TABLE_SCHEMA<>'loop_analytics' OR NOT EXISTS (SELECT 1 FROM information_schema.VIEWS v WHERE v.TABLE_SCHEMA=p.TABLE_SCHEMA AND v.TABLE_NAME=p.TABLE_NAME))")"
check "컬럼 단위 권한 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.COLUMN_PRIVILEGES WHERE GRANTEE=$PM_G")"

echo "== 3) analytics_definer"
check "계정 잠금" "Y" "$(q "SELECT account_locked FROM mysql.user WHERE user='analytics_definer' AND host='localhost'")"
check "전역 권한(USAGE 제외) 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.USER_PRIVILEGES WHERE GRANTEE=$DEF_G AND PRIVILEGE_TYPE<>'USAGE'")"
check "스키마 단위 권한 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.SCHEMA_PRIVILEGES WHERE GRANTEE=$DEF_G")"
check "테이블 단위 권한 없음" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.TABLE_PRIVILEGES WHERE GRANTEE=$DEF_G")"
check "컬럼 권한은 SELECT만" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.COLUMN_PRIVILEGES WHERE GRANTEE=$DEF_G AND PRIVILEGE_TYPE<>'SELECT'")"
check "금지 컬럼 권한 없음 (본문·비밀번호·식별자·자유입력)" "0" \
  "$(q "SELECT COUNT(*) FROM information_schema.COLUMN_PRIVILEGES WHERE GRANTEE=$DEF_G AND TABLE_SCHEMA='$APP_DB' AND (
         (TABLE_NAME='users' AND COLUMN_NAME IN ('password','provider_id','user_id','nickname','blocked_user_id'))
      OR (TABLE_NAME='messages' AND COLUMN_NAME IN ('content','image_group_id'))
      OR (TABLE_NAME='chat_rooms' AND COLUMN_NAME='name')
      OR (TABLE_NAME='companion_posts' AND COLUMN_NAME='message_to_companion')
      OR (TABLE_NAME='user_hashtags' AND COLUMN_NAME='tag')
      OR (TABLE_NAME='mail_logs' AND COLUMN_NAME IN ('subject','fail_reason'))
      OR (TABLE_NAME='concert_imports' AND COLUMN_NAME='reject_reason')
      OR TABLE_NAME IN ('inquiries','reports','report_images','sanction_records','blocks','admin_access_logs'))")"
echo "     (참고) 컬럼 권한 수: $(q "SELECT COUNT(*) FROM information_schema.COLUMN_PRIVILEGES WHERE GRANTEE=$DEF_G")"

echo "== 4) View 26개 실제 조회 (definer 컬럼 권한으로 동작하는지)"
views="$(q "SELECT TABLE_NAME FROM information_schema.VIEWS WHERE TABLE_SCHEMA='loop_analytics' ORDER BY TABLE_NAME")"
#   COUNT(*)는 옵티마이저가 일부 컬럼 계산을 건너뛸 수 있어, 모든 컬럼을 실제로 읽는 SELECT * LIMIT 1 로 확인한다
for v in $views; do
  if out="$(q "SELECT * FROM loop_analytics.\`$v\` LIMIT 1" 2>&1 >/dev/null)" && [[ -z "$out" ]]; then
    echo "PASS $v"
  else
    echo "FAIL $v: $out"; fail=1
  fi
done

echo
[[ $fail -eq 0 ]] && { echo "RESULT: PASS"; exit 0; } || { echo "RESULT: FAIL"; exit 1; }
