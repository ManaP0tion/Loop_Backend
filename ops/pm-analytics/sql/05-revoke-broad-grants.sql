-- =====================================================================
-- 05. (기존 설치 환경 전용) 넓은 권한 회수
--   이전 버전 설치에서 준 스키마·DB 전체 권한을 회수한다.
--   ⚠️ 직접 실행하지 말고 tools/migrate-least-privilege.sh 로 실행한다
--      (좁은 권한 02a·03a 부여 → 확인 → 이 파일 → View 26개 조회 검증 → 실패 시 95로 자동 복구).
--   신규 설치에는 필요 없다 (넓은 권한을 처음부터 주지 않는다).
--   서비스 영향 없음. 이미 접속 중인 PM 세션도 다음 쿼리부터 바뀐 권한이 적용된다.
-- =====================================================================

REVOKE SELECT ON loop_analytics.* FROM 'pm_reader'@'__PM_HOST__';
REVOKE SELECT ON `__APP_DB__`.* FROM 'analytics_definer'@'localhost';
REVOKE SELECT ON loop_analytics_private.* FROM 'analytics_definer'@'localhost';

SHOW GRANTS FOR 'pm_reader'@'__PM_HOST__';
SHOW GRANTS FOR 'analytics_definer'@'localhost';
