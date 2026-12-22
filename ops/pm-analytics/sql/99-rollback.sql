-- =====================================================================
-- 99. 롤백 (MySQL root)
--   서비스 영향: 없음 (앱 DB의 테이블·데이터는 건드리지 않는다)
--   __PM_HOST__ 는 install 때와 같은 값으로 치환한다.
-- =====================================================================

-- [1단계] PM 접근만 끊기 (View·salt는 남겨 두어 재개 시 같은 가명 키 유지)
--   접속 중인 세션 확인 후 필요하면 KILL <id>;
SELECT id, user, host, db, command, time FROM information_schema.PROCESSLIST WHERE user = 'pm_reader';
DROP USER IF EXISTS 'pm_reader'@'__PM_HOST__';

-- [2단계] 분석 View 전체 제거 (가명 키 체계는 salt가 남아 있으면 재설치 시 그대로 복원된다)
-- DROP DATABASE IF EXISTS loop_analytics;

-- [3단계] 완전 제거 - salt까지 지운다. 다시 설치하면 새 salt → 가명 키가 모두 바뀐다 (PM의 이전 분석과 연결 불가)
-- DROP DATABASE IF EXISTS loop_analytics_private;
-- DROP USER IF EXISTS 'analytics_definer'@'localhost';
