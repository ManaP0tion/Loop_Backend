#!/usr/bin/env bash
# MySQL 재생성 직후 Spring DB 연결 복구와 주요 API 확인 (읽기 요청만)
#   bash smoke-check.sh https://dev-api.loop.io.kr
# 첫 1~2회는 Hikari가 끊긴 연결을 교체하느라 실패할 수 있다 → 30초 동안 재시도한다.
# 하나라도 실패하면 종료 코드 1.
set -u
BASE="${1:?API 주소 (예: https://dev-api.loop.io.kr)}"
SINCE="${SINCE:-10m}"

check() {
  local path="$1" code
  for i in $(seq 1 6); do
    code="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "$BASE$path")"
    [[ "$code" == 200 ]] && { echo "OK   $code $path"; return 0; }
    sleep 5
  done
  echo "FAIL $code $path"; return 1
}

fail=0
check "/api/concerts/categories"                    || fail=1   # DB 조회
check "/api/concerts?section=DOMESTIC_TOUR&period=UPCOMING&size=5" || fail=1   # DB 조회 (목록, 필수 파라미터)
check "/api/artists"                                || fail=1   # DB 조회
check "/api/auth/kakao/client-id"                   || fail=1   # DB 미사용 (앱 자체 생존)

echo "----- spring 상태"
docker inspect loop-spring -f 'status={{.State.Status}} started={{.State.StartedAt}} restarts={{.RestartCount}}'
echo "----- 최근 $SINCE DB 연결 관련 로그 (경고·오류)"
docker logs --since="$SINCE" loop-spring 2>&1 \
  | grep -iE 'hikari|communications link|connection is not available|CannotCreateTransaction|JDBCConnectionException' \
  | tail -20 || true

echo "추가 수동 확인: 앱에서 로그인 / 채팅 메시지 1건 전송 / 마이페이지 조회"
if [[ $fail -eq 0 ]]; then
  echo "RESULT: PASS"
else
  echo "RESULT: FAIL → INSTALL.md 롤백 R-3 참고"
  exit 1
fi
