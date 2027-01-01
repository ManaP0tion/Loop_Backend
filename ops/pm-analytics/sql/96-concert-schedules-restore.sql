-- =====================================================================
-- 96. 공연 일정 구조 변경을 되돌릴 때 - 옛 View·권한으로 복원 (MySQL root)
--   언제: 앱을 멈춘 뒤, **99-rollback-before-open.sql보다 먼저**(L2면 95b 다음, 99 전).
--     - 옛 View가 읽는 옛 테이블·watch_day는 99 전에도 있다(95b가 새 글의 watch_day를 채운 뒤다).
--     - 99가 새 테이블을 지우기 전에 새 View를 없애야 '없는 테이블을 읽는 View'가 생기지 않는다.
--     - 새 테이블·컬럼의 권한은 테이블을 지워도 MySQL에 남는다 → 테이블이 있을 때 회수한다.
--   옛 권한을 다시 준다: 이관 뒤 새로 설치한 환경에는 옛 권한이 없다(이미 있으면 그대로다).
--   서비스 영향: 없음. 몇 번이든 실행할 수 있다.
-- =====================================================================
USE loop_analytics;

DROP VIEW IF EXISTS v_concert_schedules;
DROP VIEW IF EXISTS v_performance_schedules;
REVOKE IF EXISTS SELECT ON loop_analytics.v_concert_schedules FROM 'pm_reader'@'__PM_HOST__' IGNORE UNKNOWN USER;
REVOKE IF EXISTS SELECT ON loop_analytics.v_performance_schedules FROM 'pm_reader'@'__PM_HOST__' IGNORE UNKNOWN USER;

GRANT SELECT (concert_id, show_date, start_time) ON `__APP_DB__`.concert_showtimes TO 'analytics_definer'@'localhost';
GRANT SELECT (performance_id, day_no) ON `__APP_DB__`.performance_days TO 'analytics_definer'@'localhost';
GRANT SELECT (watch_day) ON `__APP_DB__`.companion_posts TO 'analytics_definer'@'localhost';

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_concert_showtimes AS
SELECT st.concert_id, st.show_date, st.start_time
FROM `__APP_DB__`.concert_showtimes st;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_performance_days AS
SELECT pd.performance_id, pd.day_no
FROM `__APP_DB__`.performance_days pd;

CREATE OR REPLACE DEFINER = 'analytics_definer'@'localhost' SQL SECURITY DEFINER
VIEW v_companion_posts AS
SELECT
  LEFT(SHA2(CONCAT(s.salt, ':p:', cp.id), 256), 16)                 AS post_key,
  LEFT(SHA2(CONCAT(s.salt, ':u:', cp.user_id), 256), 16)            AS user_key,
  cp.concert_id,
  cp.watch_day,
  cp.watch_style,
  cp.visible + 0                                                    AS visible,
  cp.same_gender_only + 0                                           AS same_gender_only,
  CAST(DATE_FORMAT(cp.created_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS created_hour,
  CAST(DATE_FORMAT(cp.updated_at, '%Y-%m-%d %H:00:00') AS DATETIME) AS updated_hour
FROM `__APP_DB__`.companion_posts cp
JOIN loop_analytics_private.pseudo_salt s ON s.id = 1;

-- 옛 View를 만든 뒤 새 권한 회수(새 v_companion_posts가 schedule_id를 읽던 것은 위에서 바뀌었다)
REVOKE IF EXISTS SELECT (id, concert_id, show_date, start_time) ON `__APP_DB__`.concert_schedules FROM 'analytics_definer'@'localhost';
REVOKE IF EXISTS SELECT (performance_id, schedule_id) ON `__APP_DB__`.performance_schedules FROM 'analytics_definer'@'localhost';
REVOKE IF EXISTS SELECT (schedule_id) ON `__APP_DB__`.companion_posts FROM 'analytics_definer'@'localhost';
