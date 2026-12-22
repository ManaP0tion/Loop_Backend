-- =====================================================================
-- 95. (마이그레이션 롤백) 넓은 권한 복구
--   05 이후 View 조회가 실패하면 tools/migrate-least-privilege.sh 가 자동으로 실행한다.
--   수동 실행도 가능. 좁은 권한(02a·03a)은 남겨 둔다 (넓은 권한과 함께 있어도 무해).
--   서비스 영향 없음.
-- =====================================================================

GRANT SELECT ON `__APP_DB__`.* TO 'analytics_definer'@'localhost';
GRANT SELECT ON loop_analytics_private.* TO 'analytics_definer'@'localhost';
GRANT SELECT ON loop_analytics.* TO 'pm_reader'@'__PM_HOST__';

SHOW GRANTS FOR 'pm_reader'@'__PM_HOST__';
SHOW GRANTS FOR 'analytics_definer'@'localhost';
