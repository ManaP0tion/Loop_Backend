-- =====================================================================
-- 90. 정리 - 검증 기간이 끝나고 구버전으로 돌아갈 일이 없다고 정한 뒤(README 8단계)
--   이 스크립트 뒤에는 구버전 코드를 다시 띄울 수 없다(옛 테이블이 없다). 되돌리려면 백업 복구뿐이다.
--   실행 전: 백업, PM 분석 권한 정리(ops/pm-analytics/sql/07-concert-schedules-cleanup.sql)를 먼저
--   실행 전 확인: 60-verify-kopis.sql 모두 PASS, 운영에서 일정 관련 오류가 없었다
-- =====================================================================

-- 옛 유니크(user_id, concert_id, watch_day) → watch_day 컬럼. user_id FK는 새 유니크(uq_companion_user_schedule)가 받친다
ALTER TABLE companion_posts DROP INDEX uq_user_concert_watch_day;
ALTER TABLE companion_posts DROP COLUMN watch_day;

DROP TABLE concert_showtimes;
DROP TABLE performance_days;
DROP TABLE mig_kopis_showtime_targets;
DROP TABLE IF EXISTS mig_concert_dates_backup;   -- 05로 날짜를 고쳤을 때만 있다
