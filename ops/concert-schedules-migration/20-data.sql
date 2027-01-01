-- =====================================================================
-- 20. 데이터 옮기기 (옛 테이블은 읽기만 한다 - 지우거나 고치지 않는다)
--   실행: 10-schema.sql 다음. 앱은 멈춘 상태
--   한 번만 실행한다. 두 번 실행하면 일정 INSERT가 유니크 제약(uq_concert_schedule_date)에 걸려 멈춘다(중복이 생기지 않는다).
--   실패하면: 99-rollback-before-open.sql → 10부터 다시
-- =====================================================================

-- 1) 공연 일정: 기간이 있는 공연의 시작일~종료일 매일. 그날 시각 행이 있으면 그 시각(시각 미정이면 NULL)
--    기간 밖 날짜의 시각 행, 날짜 미정 공연의 시각 행은 옮기지 않는다(00-precheck R1·R2 - 예전 화면에도 안 보이던 값)
--    같은 날짜에 같은 시각 행이 여러 개면 하나로 합쳐진다(R3). 서로 다른 시각이면 00-precheck B4에서 막았다.
INSERT INTO concert_schedules (concert_id, show_date, start_time)
WITH RECURSIVE days AS (
  SELECT c.id AS concert_id, c.start_date AS show_date, c.end_date
  FROM concerts c
  WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL AND c.start_date <= c.end_date
  UNION ALL
  SELECT concert_id, show_date + INTERVAL 1 DAY, end_date FROM days WHERE show_date < end_date
)
SELECT d.concert_id, d.show_date,
       (SELECT MAX(st.start_time) FROM concert_showtimes st
         WHERE st.concert_id = d.concert_id AND st.show_date = d.show_date)
FROM days d;

-- 2) KOPIS 공연 시각 보정 대상: 기간은 있는데 시각 행이 하나도 없던 공연
--    (예전 화면은 이 공연만 KOPIS 시간 안내를 그때그때 해석해 보여줬다 - 일회성 Java 작업이 같은 규칙으로 채운다)
INSERT INTO mig_kopis_showtime_targets (concert_id)
SELECT c.id FROM concerts c
WHERE c.start_date IS NOT NULL AND c.end_date IS NOT NULL AND c.start_date <= c.end_date
  AND NOT EXISTS (SELECT 1 FROM concert_showtimes st WHERE st.concert_id = c.id);

-- 3) 페스티벌 라인업 출연일: DAY n → 시작일 + (n - 1)일의 일정. 단독 공연 출연 정보는 연결하지 않는다(정책)
INSERT INTO performance_schedules (performance_id, schedule_id)
SELECT pd.performance_id, cs.id
FROM performance_days pd
JOIN performances p ON p.id = pd.performance_id
JOIN concerts c ON c.id = p.concert_id
JOIN concert_schedules cs ON cs.concert_id = c.id AND cs.show_date = c.start_date + INTERVAL (pd.day_no - 1) DAY
WHERE c.category = 'FESTIVAL';

-- 4) 동행글 관람일: DAYn → 시작일 + (n - 1)일의 일정
UPDATE companion_posts cp
JOIN concerts c ON c.id = cp.concert_id
JOIN concert_schedules cs
  ON cs.concert_id = c.id
 AND cs.show_date = c.start_date + INTERVAL (CAST(SUBSTRING(cp.watch_day, 4) AS UNSIGNED) - 1) DAY
SET cp.schedule_id = cs.id
WHERE cp.schedule_id IS NULL;
