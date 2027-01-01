-- =====================================================================
-- 07. 공연 일정 구조 변경 - 옛 구조 권한 회수 (MySQL root)
--   언제: 앱 DB 정리(ops/concert-schedules-migration/90-cleanup.sql) 바로 전
--   MySQL은 테이블·컬럼을 지워도 그 권한을 자동으로 지우지 않는다 - 남은 권한이 나중에 같은 이름의 테이블에 붙지 않게 먼저 회수한다.
--   이 시점의 View(02-views.sql 최신)는 옛 테이블·watch_day를 읽지 않는다.
--   서비스 영향: 없음
-- =====================================================================
-- IF EXISTS: 이관 뒤에 새로 설치한 환경(02a 최신)에는 이 권한이 없다 - 있으면 회수, 없으면 넘어간다(MySQL 8.0.30+)
REVOKE IF EXISTS SELECT (concert_id, show_date, start_time) ON `__APP_DB__`.concert_showtimes FROM 'analytics_definer'@'localhost';
REVOKE IF EXISTS SELECT (performance_id, day_no) ON `__APP_DB__`.performance_days FROM 'analytics_definer'@'localhost';
REVOKE IF EXISTS SELECT (watch_day) ON `__APP_DB__`.companion_posts FROM 'analytics_definer'@'localhost';

-- 확인: 아래 결과가 비어 있어야 한다
SELECT table_name, column_name FROM information_schema.column_privileges
WHERE grantee = '''analytics_definer''@''localhost''' AND table_schema = '__APP_DB__'
  AND (table_name IN ('concert_showtimes', 'performance_days') OR (table_name = 'companion_posts' AND column_name = 'watch_day'));
